package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.archive.*;
import datatransfer.selection.SelectionPlanner;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.profile.ProfileLoader;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer profilinde açıkça hedefe bırakılan kolonları gerçek DEFAULT ve FK üzerinden sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class TargetGeneratedIT {
    @TempDir Path directory;
    @Test void readsGeneratedUniqueAndAuditValuesAndRewritesChildReference()throws Exception {
        generatedColumns(false);
    }
    @Test void preservesStableKeyWhenGeneratedUniqueValueResolvesOriginalCollision()throws Exception {
        generatedColumns(true);
    }
    @Test void ignoresSourceWidthForExplicitlyTargetGeneratedAuditColumn()throws Exception {
        generatedColumns(false,true);
    }
    private void generatedColumns(boolean preserve)throws Exception {
        generatedColumns(preserve,false);
    }
    private void generatedColumns(boolean preserve,boolean narrowAudit)throws Exception {
        try(var fixture=new OracleTestFixture()) {
            var session=new OracleSession(fixture.connection());fixture.createSequence("_IDQ");fixture.createSequence("_ALTQ");
            String parent="ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,AUDIT_TEXT VARCHAR2(30 CHAR) NOT NULL,ALT NUMBER NOT NULL UNIQUE,R RAW(16),D DATE,TS TIMESTAMP(9),TZ TIMESTAMP(9) WITH TIME ZONE,NV NVARCHAR2(20),NC NCHAR(4),C CHAR(4 CHAR)";
            fixture.createTable("_SP",parent);
            fixture.createTable("_TP","ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,AUDIT_TEXT VARCHAR2(30 CHAR) DEFAULT 'created' NOT NULL,ALT NUMBER DEFAULT "+fixture.qualified(fixture.table("_ALTQ"))+".NEXTVAL NOT NULL UNIQUE,R RAW(16) DEFAULT HEXTORAW('00FFAA'),D DATE DEFAULT TO_DATE('2026-02-03 04:05:06','YYYY-MM-DD HH24:MI:SS'),TS TIMESTAMP(9) DEFAULT TIMESTAMP '2026-02-03 04:05:06.123456789',TZ TIMESTAMP(9) WITH TIME ZONE DEFAULT TO_TIMESTAMP_TZ('2026-07-03 04:05:06.123456789 Europe/Berlin','YYYY-MM-DD HH24:MI:SS.FF9 TZR'),NV NVARCHAR2(20) DEFAULT N'İğ',NC NCHAR(4) DEFAULT N'İğ',C CHAR(4 CHAR) DEFAULT 'AB'");
            fixture.createTable("_SC","ID NUMBER PRIMARY KEY,P_ALT NUMBER NOT NULL,FOREIGN KEY(P_ALT) REFERENCES "+fixture.qualified(fixture.table("_SP"))+"(ALT)");
            fixture.createTable("_TC","ID NUMBER PRIMARY KEY,P_ALT NUMBER NOT NULL,FOREIGN KEY(P_ALT) REFERENCES "+fixture.qualified(fixture.table("_TP"))+"(ALT)");
            if(narrowAudit)fixture.execute("ALTER TABLE "+fixture.qualified(fixture.table("_TP"))+" MODIFY AUDIT_TEXT VARCHAR2(8 CHAR)");
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_SP"))+" (ID,CODE,AUDIT_TEXT,ALT) VALUES(1,'P1','source audit value',111)");fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_SC"))+" VALUES(2,111)");fixture.connection().commit();
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_TP"))+" (ID,CODE,AUDIT_TEXT,ALT) VALUES(9,'OTHER','existing',111)");fixture.connection().commit();
            for(String suffix:List.of("_SP","_TP","_SC","_TC"))fixture.awaitFlashbackReady(suffix);
            var columns=new ArrayList<>(List.of(column("ID",OracleType.NUMBER,false),column("CODE",OracleType.VARCHAR2,false),column("AUDIT_TEXT",OracleType.VARCHAR2,true),column("ALT",OracleType.NUMBER,true)));
            var extra=Map.of("R",OracleType.RAW,"D",OracleType.DATE,"TS",OracleType.TIMESTAMP,"TZ",OracleType.TIMESTAMP_WITH_TIME_ZONE,"NV",OracleType.NVARCHAR2,"NC",OracleType.NCHAR,"C",OracleType.CHAR);
            extra.forEach((name,type)->columns.add(new ColumnRule(name,type,true,true,false,false,null,true)));
            var p=new TableProfile(fixture.table("_SP"),fixture.table("_TP"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),columns,List.of("CODE"),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_IDQ")));
            var c=new TableProfile(fixture.table("_SC"),fixture.table("_TC"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(column("ID",OracleType.NUMBER,false),column("P_ALT",OracleType.NUMBER,false)),List.of(),new IdStrategy(IdStrategyType.PRESERVE,null));
            var tables=List.of(p,c);var roots=tables.stream().map(t->new RootSelection(t.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.<List<String>>of())).toList();
            var profile=new Profile(1,"target-generated",tables,roots,List.of(),TransferLimits.defaults());var json=new com.fasterxml.jackson.databind.ObjectMapper();String encoded=json.writeValueAsString(profile);
            assertEquals(profile,new ProfileLoader().parse(encoded));assertFalse(json.valueToTree(column("ID",OracleType.NUMBER,false)).has("targetGenerated"));
            var keys=new ArchiveTestKeys();var path=directory.resolve("generated-columns.odtp");
            try(var selection=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),path);}
            try(var verified=new PackageVerifier().verify(path,keys)) {
                var preview=new ConflictScanner().preview(session,verified,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));
                var decisions=preview.rows().keySet().stream().map(id->new RowDecision(id,id.table().equals(p.table())&&!preserve?DecisionAction.INSERT_NEW:DecisionAction.INSERT_PRESERVE,null,Set.of(),Set.of())).toList();
                var plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,decisions),profile,verified);var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,store);for(var id:plan.rows().keySet())allocator.allocate(id);
                var parentId=plan.rows().keySet().stream().filter(id->id.table().equals(p.table())).findFirst().orElseThrow();var childId=plan.rows().keySet().stream().filter(id->id.table().equals(c.table())).findFirst().orElseThrow();
                assertTrue(plan.potentialChanges().get(parentId).contains("ALT"));var rewriter=new ReferenceRewriter();var parentRow=rewriter.rewrite(verified.readRow(parentId),store);
                var pending=new HashSet<>(extra.keySet());pending.addAll(Set.of("ALT","AUDIT_TEXT"));assertEquals(pending,parentRow.pendingColumns());assertNotNull(parentRow.key());assertThrows(IllegalStateException.class,()->rewriter.rewrite(verified.readRow(childId),store));
                var writer=new OracleInsertWriter(session);var inserted=writer.insert(parentRow,store,verified);
                assertEquals("created",inserted.values().get("AUDIT_TEXT").value());assertEquals("100",inserted.values().get("ALT").value());
                assertEquals(preserve?"1":"100",inserted.key().values().getFirst().value());
                assertEquals("00FFAA",inserted.values().get("R").value());assertEquals("2026-02-03T04:05:06",inserted.values().get("D").value());
                assertEquals("2026-02-03T04:05:06.123456789",inserted.values().get("TS").value());assertEquals("2026-07-03T04:05:06.123456789+02:00",inserted.values().get("TZ").value());assertEquals("Europe/Berlin",inserted.values().get("TZ").zoneId());
                assertEquals("İğ",inserted.values().get("NV").value());assertEquals("İğ  ",inserted.values().get("NC").value());assertEquals("AB  ",inserted.values().get("C").value());
                var childRow=rewriter.rewrite(verified.readRow(childId),store);assertEquals("100",childRow.values().get("P_ALT").value());writer.insert(childRow,store,verified);
                assertEquals("111",verified.readRow(parentId).values().get("ALT").value());
            }
        }
    }
    private ColumnRule column(String name,OracleType type,boolean generated){return new ColumnRule(name,type,false,true,false,false,null,generated);}
}
