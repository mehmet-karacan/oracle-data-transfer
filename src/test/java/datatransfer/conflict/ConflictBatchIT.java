package datatransfer.conflict;

import datatransfer.archive.*;
import datatransfer.codec.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.selection.SelectionPlanner;
import java.lang.reflect.*;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static datatransfer.oracle.OracleTestFixture.column;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer önizlemesinin sayısal birleşik anahtarları toplu sorgularken özgün hedef SCN'sini koruduğunu sınar.
 * Gerçek Oracle adaylarını ve LOB özetlerini kontrol eder. Sorgu sayısı kayıt başına okuma gerilemesini yakalar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class ConflictBatchIT {
    @TempDir Path directory;
    @Test void numericBatchRejectsInvalidPayloadButDoesNotMatchUnrepresentableGeneratedKeys()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_NG","ID NUMBER(2) PRIMARY KEY,VALUE_NUM NUMBER(2) NOT NULL");
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_NG"))+" VALUES(1,7)");fixture.connection().commit();fixture.awaitFlashbackReady("_NG");
            var table=fixture.profileTable("_NG",List.of("ID"),List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,true,null,true),
                column("VALUE_NUM",OracleType.NUMBER,false,false)));
            var session=new OracleSession(fixture.connection());var metadata=new OracleMetadataReader().inspectTable(session,table.table()).orElseThrow();
            var identity=new SourceDatabaseIdentity("SRC","SRC","PDB");var inputs=new ArrayList<RowEnvelope>();
            for(String id:List.of("1","999"))inputs.add(new RowEnvelope(1,new SourceRowId(identity,table.table(),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,id)))),
                Map.of("ID",new EncodedValue(OracleType.NUMBER,id,null),"VALUE_NUM",new EncodedValue(OracleType.NUMBER,"8",null))));
            try(var reader=TargetSnapshotReader.open(session)) {
                var matches=reader.matchBatch(table,metadata,inputs,ref->{throw new AssertionError();},TransferLimits.defaults());
                assertEquals(2,matches.get(inputs.getFirst().id()).size());assertTrue(matches.get(inputs.get(1).id()).isEmpty());
                assertEquals("7",matches.get(inputs.getFirst().id()).getFirst().preimage().get("VALUE_NUM").value());
                var invalid=new RowEnvelope(1,inputs.getFirst().id(),Map.of("ID",new EncodedValue(OracleType.NUMBER,"1",null),"VALUE_NUM",new EncodedValue(OracleType.NUMBER,"999",null)));
                assertThrows(IllegalArgumentException.class,()->reader.matchBatch(table,metadata,List.of(invalid),ref->{throw new AssertionError();},TransferLimits.defaults()));
                assertThrows(java.io.IOException.class,()->reader.matchBatch(table,metadata,List.of(inputs.getFirst()),ref->{throw new AssertionError();},new TransferLimits(10,4096,32,1024,1024)));
            }
        }
    }
    @Test void previewsCompositeNumericKeysInBatchesWithoutLosingCandidatesOrSnapshot()throws Exception {
        try(var fixture=new OracleTestFixture();var writer=new OracleTestFixture()) {
            var keys=new ArchiveTestKeys();
            String ddl="ID NUMBER,PART NUMBER,VALUE_NUM NUMBER NOT NULL,B BLOB,PRIMARY KEY(ID,PART)";
            fixture.createTable("_BS",ddl);fixture.createTable("_BT",ddl);
            String source=fixture.qualified(fixture.table("_BS")),target=fixture.qualified(fixture.table("_BT"));
            fixture.execute("INSERT INTO "+source+" SELECT LEVEL,MOD(LEVEL,3),LEVEL*7,HEXTORAW('CAFE') FROM DUAL CONNECT BY LEVEL<=257");
            fixture.execute("INSERT INTO "+target+" SELECT LEVEL,MOD(LEVEL,3),LEVEL*9,HEXTORAW('BEEF') FROM DUAL CONNECT BY LEVEL<=200");
            fixture.execute("INSERT INTO "+target+" VALUES(201,99,-99,HEXTORAW('BEEF'))");
            fixture.connection().commit();fixture.awaitFlashbackReady("_BS");fixture.awaitFlashbackReady("_BT");
            var base=fixture.profileTable("_BS",List.of("ID","PART"),List.of(column("ID",OracleType.NUMBER,false,false),
                column("PART",OracleType.NUMBER,false,false),column("VALUE_NUM",OracleType.NUMBER,false,false),column("B",OracleType.BLOB,true,false)));
            var table=new TableProfile(base.table(),fixture.table("_BT"),base.key(),base.columns(),List.of("ID","PART"),base.idStrategy());
            var profile=new Profile(1,"batch-preview",List.of(table),List.of(new RootSelection(table.table(),List.of(
                new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())),List.of(),TransferLimits.defaults());
            var session=new OracleSession(fixture.connection());Path archive=directory.resolve("batch.odtp");
            try(var selection=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))) {
                new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),archive);
            }
            var count=new AtomicInteger();
            var connection=(Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args)->{
                if(method.getName().equals("prepareStatement")&&args[0] instanceof String sql&&sql.contains(" AS OF SCN ")&&sql.contains(target)) {
                    if(count.incrementAndGet()==1){writer.execute("UPDATE "+target+" SET VALUE_NUM=-1");writer.connection().commit();}
                }
                try{return method.invoke(fixture.connection(),args);}catch(InvocationTargetException failure){throw failure.getCause();}
            });
            try(var verified=new PackageVerifier().verify(archive,keys)) {
                var preview=new ConflictScanner().preview(new OracleSession(connection),verified,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));
                assertEquals(257,preview.rows().size());
                for(var entry:preview.rows().entrySet()) {
                    int id=Integer.parseInt(entry.getKey().key().values().getFirst().value());
                    var match=entry.getValue().match();
                    if(id>200){assertEquals(MatchResolution.Status.NONE,match.status());continue;}
                    assertEquals(MatchResolution.Status.VERIFIED,match.status());
                    assertEquals(Set.of(MatchRule.Kind.PRIMARY_KEY,MatchRule.Kind.UNIQUE_INDEX,MatchRule.Kind.BUSINESS_KEY),
                        match.candidates().stream().map(c->c.rule().kind()).collect(java.util.stream.Collectors.toSet()));
                    for(var candidate:match.candidates()) {
                        assertEquals(List.of(Integer.toString(id),Integer.toString(id%3)),candidate.target().key().values().stream().map(OracleValue::value).toList());
                        assertEquals(Integer.toString(id*9),candidate.preimage().get("VALUE_NUM").value());
                        assertEquals(2,candidate.preimage().get("B").lob().byteLength());
                        assertEquals("17e117288642879110850b62f83cb13d07e7961e321c1c762ff5e5ab83029c7c",candidate.preimage().get("B").lob().sha256());
                    }
                }
                assertTrue(count.get()<=8,"257 kayıt için hedef sorgusu: "+count.get());
            }
            try(var statement=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+target+" WHERE VALUE_NUM=-1");var rows=statement.executeQuery()) {
                assertTrue(rows.next());assertEquals(201,rows.getInt(1));
            }
        }
    }
}
