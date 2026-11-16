package datatransfer.conflict;

import datatransfer.model.*;
import datatransfer.codec.*;
import datatransfer.oracle.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer hedef adaylarını gerçek Oracle anahtar, NULL ve metin kurallarıyla salt okunur sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TargetSnapshotReaderIT {
    private OracleTestFixture fixture;
    private TableProfile table;
    private TableMetadata metadata;
    private OracleSession session;
    @BeforeAll void setup()throws Exception {
        fixture=new OracleTestFixture();
        fixture.createTable("_MATCH","ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,A NUMBER,B NUMBER,PAD CHAR(8 CHAR) UNIQUE,VALUE VARCHAR2(40 CHAR),UNIQUE(A,B)");
        fixture.execute("INSERT INTO "+q()+" VALUES(1,'existing',5,NULL,'same','target-value')");
        fixture.execute("INSERT INTO "+q()+" VALUES(9,'business',NULL,NULL,'other','second-value')");
        fixture.connection().commit();fixture.awaitFlashbackReady("_MATCH");session=new OracleSession(fixture.connection());
        var same=fixture.profileTable("_MATCH",List.of("ID"),List.of(col("ID",OracleType.NUMBER,false),col("CODE",OracleType.VARCHAR2,false),
            col("A",OracleType.NUMBER,true),col("B",OracleType.NUMBER,true),col("PAD",OracleType.CHAR,true),col("VALUE",OracleType.VARCHAR2,true)));
        table=new TableProfile(new TableId(fixture.owner,"SOURCE"),same.target(),same.key(),same.columns(),List.of("CODE"),same.idStrategy());
        metadata=new OracleMetadataReader().inspectTable(session,table.target()).orElseThrow();
    }
    @AfterAll void cleanup()throws Exception {if(fixture!=null)fixture.close();}
    @Test void samePkDifferentBusinessRecordIsNotReusable()throws Exception {
        try(var reader=TargetSnapshotReader.open(session)) {
            var matches=reader.match(table,metadata,row("1","new-code",null,null,null),ref->{throw new AssertionError();},TransferLimits.defaults());
            var result=new MatchResolver().resolve(row("1","new-code",null,null,null).id(),matches);
            assertEquals(MatchResolution.Status.UNVERIFIED,result.status());
            assertTrue(matches.stream().anyMatch(c->c.rule().kind()==MatchRule.Kind.PRIMARY_KEY));
        }
    }
    @Test void uniqueKeysPointToDifferentRows()throws Exception {
        try(var reader=TargetSnapshotReader.open(session)) {
            var input=row("1","business",null,null,null);var result=new MatchResolver().resolve(input.id(),reader.match(table,metadata,input,ref->{throw new AssertionError();},TransferLimits.defaults()));
            assertEquals(MatchResolution.Status.AMBIGUOUS,result.status());
            assertEquals(Set.of("1","9"),result.candidates().stream().map(c->c.target().key().values().getFirst().value()).collect(java.util.stream.Collectors.toSet()));
        }
    }
    @Test void newIdDoesNotHideUniqueCollision()throws Exception {
        try(var reader=TargetSnapshotReader.open(session)) {
            var matches=reader.match(table,metadata,row("100","business",null,null,null),ref->{throw new AssertionError();},TransferLimits.defaults());
            assertTrue(matches.stream().anyMatch(c->c.rule().kind()==MatchRule.Kind.UNIQUE_CONSTRAINT&&c.rule().columns().equals(List.of("CODE"))));
        }
    }
    @Test void partiallyNullUniqueKeysStillCollideButAllNullKeysDoNot()throws Exception {
        try(var reader=TargetSnapshotReader.open(session)) {
            var matches=reader.match(table,metadata,row("100","new-code","5",null,null),ref->{throw new AssertionError();},TransferLimits.defaults());
            assertTrue(matches.stream().anyMatch(c->c.rule().columns().equals(List.of("A","B"))));
            assertTrue(reader.match(table,metadata,row("100","new-code",null,null,null),ref->{throw new AssertionError();},TransferLimits.defaults()).isEmpty());
        }
    }
    @Test void databaseComparisonRulesAreUsedWithCharPaddingAndSessionNls()throws Exception {
        fixture.execute("ALTER SESSION SET NLS_COMP=LINGUISTIC");fixture.execute("ALTER SESSION SET NLS_SORT=BINARY_CI");
        try(var reader=TargetSnapshotReader.open(session)) {
            var matches=reader.match(table,metadata,row("100","BUSINESS",null,null,"same"),ref->{throw new AssertionError();},TransferLimits.defaults());
            assertTrue(matches.stream().anyMatch(c->c.rule().columns().equals(List.of("PAD"))));
            assertFalse(matches.stream().anyMatch(c->c.rule().columns().equals(List.of("CODE"))));
        } finally {fixture.execute("ALTER SESSION SET NLS_COMP=BINARY");fixture.execute("ALTER SESSION SET NLS_SORT=BINARY");}
    }
    @Test void batchesWithOtherUniqueKeysKeepPartialNullAndCharComparisonRules()throws Exception {
        fixture.execute("ALTER SESSION SET NLS_COMP=LINGUISTIC");fixture.execute("ALTER SESSION SET NLS_SORT=BINARY_CI");
        var inputs=List.of(row("100","new-code","5",null,null),row("101","BUSINESS",null,null,"same"),
            row("102","business",null,null,null),row("103","new-code",null,null,null));
        try(var reader=TargetSnapshotReader.open(session)) {
            var matches=reader.matchBatch(table,metadata,inputs,ref->{throw new AssertionError();},TransferLimits.defaults());
            var statuses=inputs.stream().map(input->new MatchResolver().resolve(input.id(),matches.get(input.id())).status()).toList();
            assertEquals(List.of(MatchResolution.Status.UNVERIFIED,MatchResolution.Status.UNVERIFIED,MatchResolution.Status.VERIFIED,MatchResolution.Status.NONE),statuses);
            assertTrue(matches.get(inputs.getFirst().id()).stream().allMatch(c->c.rule().columns().equals(List.of("A","B"))));
            assertTrue(matches.get(inputs.get(1).id()).stream().allMatch(c->c.rule().columns().equals(List.of("PAD"))));
            assertTrue(matches.get(inputs.get(2).id()).stream().allMatch(c->c.target().key().values().getFirst().value().equals("9")));
        } finally {fixture.execute("ALTER SESSION SET NLS_COMP=BINARY");fixture.execute("ALTER SESSION SET NLS_SORT=BINARY");}
    }
    @Test void readsOneTargetSnapshotWithoutKeepingLocks()throws Exception {
        try(var reader=TargetSnapshotReader.open(session);var writer=new OracleTestFixture()) {
            writer.execute("UPDATE "+q()+" SET VALUE='changed-after-scn' WHERE ID=1");writer.connection().commit();
            var matches=reader.match(table,metadata,row("1","existing",null,null,null),ref->{throw new AssertionError();},TransferLimits.defaults());
            assertFalse(matches.isEmpty());assertEquals("target-value",matches.getFirst().preimage().get("VALUE").value());
        } finally {fixture.execute("UPDATE "+q()+" SET VALUE='target-value' WHERE ID=1");fixture.connection().commit();}
    }
    @Test void rejectsTargetPreimageThatExceedsTheRowBudget()throws Exception {
        try(var reader=TargetSnapshotReader.open(session)) {
            assertThrows(java.io.IOException.class,()->reader.match(table,metadata,row("1","existing",null,null,null),ref->{throw new AssertionError();},new TransferLimits(100,10000,128,1024,1024)));
        }
    }
    @Test void compositeKeysQuotedIdentifiersAndStandaloneUniqueIndexesAreQueriedWithBinds()throws Exception {
        fixture.createTable("_COM","\"Part Id\" NUMBER,\"Group\" NUMBER,CODE VARCHAR2(40 CHAR),PRIMARY KEY(\"Part Id\",\"Group\")");
        fixture.createIndex("_COM_UQ","ON "+fixture.qualified(fixture.table("_COM"))+" (CODE)");
        fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_COM"))+" VALUES(1,2,'business')");fixture.connection().commit();fixture.awaitFlashbackReady("_COM");
        var definition=fixture.profileTable("_COM",List.of("Part Id","Group"),List.of(col("Part Id",OracleType.NUMBER,false),col("Group",OracleType.NUMBER,false),col("CODE",OracleType.VARCHAR2,true)));
        var actual=new OracleMetadataReader().inspectTable(session,definition.table()).orElseThrow();
        var id=new SourceRowId(new SourceDatabaseIdentity("SRC","SRC","PDB"),definition.table(),new KeyTuple(List.of("Part Id","Group"),List.of(new OracleValue(OracleType.NUMBER,"8"),new OracleValue(OracleType.NUMBER,"2"))));
        var values=new HashMap<String,EncodedValue>();values.put("Part Id",value(OracleType.NUMBER,"8"));values.put("Group",value(OracleType.NUMBER,"2"));values.put("CODE",value(OracleType.VARCHAR2,"business"));
        try(var reader=TargetSnapshotReader.open(session)) {
            var matches=reader.match(definition,actual,new RowEnvelope(1,id,values),ref->{throw new AssertionError();},TransferLimits.defaults());
            assertEquals(1,matches.size());assertEquals(MatchRule.Kind.UNIQUE_INDEX,matches.getFirst().rule().kind());
            assertEquals(List.of("1","2"),matches.getFirst().target().key().values().stream().map(OracleValue::value).toList());
            values.put("CODE",value(OracleType.VARCHAR2,"x' OR 1=1 --"));
            assertTrue(reader.match(definition,actual,new RowEnvelope(1,id,values),ref->{throw new AssertionError();},TransferLimits.defaults()).isEmpty());
        }
    }
    private RowEnvelope row(String id,String code,String a,String b,String pad) {
        var values=new LinkedHashMap<String,EncodedValue>();values.put("ID",value(OracleType.NUMBER,id));values.put("CODE",value(OracleType.VARCHAR2,code));
        values.put("A",value(OracleType.NUMBER,a));values.put("B",value(OracleType.NUMBER,b));values.put("PAD",value(OracleType.CHAR,pad));values.put("VALUE",value(OracleType.VARCHAR2,"incoming-value"));
        return new RowEnvelope(1,new SourceRowId(new SourceDatabaseIdentity("SRC","SRC","PDB"),table.table(),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,id)))),values);
    }
    private EncodedValue value(OracleType type,String value){return new EncodedValue(type,value,null);}
    private ColumnRule col(String name,OracleType type,boolean nullable){return new ColumnRule(name,type,nullable,true,false,false);}
    private String q(){return fixture.qualified(fixture.table("_MATCH"));}
}
