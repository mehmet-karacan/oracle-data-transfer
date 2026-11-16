package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.archive.*;
import datatransfer.conflict.PreviewCodec;
import datatransfer.mapping.MappingState;
import datatransfer.model.*;
import datatransfer.oracle.OracleTestFixture;
import datatransfer.recovery.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer paket süreçlerinde yeniden kullanım ve dışlamanın farklı child sonuçlarını doğrular.
 * Gerçek fixture verisinde dışlanan parent için yeni child kararını reddeder ve açık düzeltilmiş planı uygular.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class PortableDecisionEffectsIT {
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();

    @Test void reusesOneParentAndExplicitlyExcludesAnotherParentWithItsChild()throws Exception {
        String launcher=System.getProperty("odt.test.launcher");assertNotNull(launcher);assertTrue(Files.isRegularFile(Path.of(launcher)));
        try(var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            String parent="ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(40 CHAR) NOT NULL";
            fixture.createTable("_SP",parent);fixture.createTableWithImmediateSegments("_TP",parent);fixture.createSequence("_PQ");fixture.createSequence("_CQ");
            for(String side:List.of("S","T"))fixture.createTableWithImmediateSegments("_"+side+"C","ID NUMBER PRIMARY KEY,P_ID NUMBER NOT NULL,NOTE VARCHAR2(40 CHAR) NOT NULL,FOREIGN KEY(P_ID) REFERENCES "+q(fixture,"_"+side+"P")+"(ID)");
            fixture.execute("INSERT INTO "+q(fixture,"_SP")+" VALUES(1,'shared-code','incoming-parent')");fixture.execute("INSERT INTO "+q(fixture,"_SP")+" VALUES(2,'excluded-code','excluded-parent')");
            fixture.execute("INSERT INTO "+q(fixture,"_SC")+" VALUES(11,1,'incoming-child')");fixture.execute("INSERT INTO "+q(fixture,"_SC")+" VALUES(22,2,'excluded-child')");
            fixture.execute("INSERT INTO "+q(fixture,"_TP")+" VALUES(90,'shared-code','keep-parent')");fixture.execute("INSERT INTO "+q(fixture,"_TP")+" VALUES(99,'sentinel-code','sentinel-parent')");
            fixture.execute("INSERT INTO "+q(fixture,"_TC")+" VALUES(999,99,'sentinel-child')");fixture.connection().commit();
            for(String suffix:List.of("_SP","_SC","_TP","_TC"))fixture.awaitFlashbackReady(suffix);
            var tables=List.of(new TableProfile(fixture.table("_SP"),fixture.table("_TP"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(number("ID"),new ColumnRule("CODE",OracleType.VARCHAR2,false,true,false,true),text("NOTE")),List.of("CODE"),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_PQ"))),
                new TableProfile(fixture.table("_SC"),fixture.table("_TC"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(number("ID"),number("P_ID"),text("NOTE")),List.of(),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_CQ"))));
            var relation=new Relation("children",fixture.table("_SP"),List.of("ID"),fixture.table("_SC"),List.of("P_ID"),RelationDirection.PARENT_TO_CHILD);
            var profile=new Profile(1,"portable-decision-effects",tables,List.of(new RootSelection(fixture.table("_SP"),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of(List.of("children")))),List.of(relation),TransferLimits.defaults());
            Path selected=directory.resolve("profile.json"),archive=directory.resolve("source.odtp"),preview=directory.resolve("preview.odto"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odto");json.writeValue(selected.toFile(),profile);
            var exported=operator.run(true,"export","--config",operator.config.toString(),"--profile",selected.toString(),"--output",archive.toString());assertEquals(0,exported.code(),exported.error());assertEquals(4,json.readTree(exported.output()).get("rowCount").asInt());
            var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,scanned.code(),scanned.error());String previewHash=json.readTree(scanned.output()).get("previewHash").asText();
            List<SourceRowId> rows;
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray());var document=new OperatorDocumentStore().open(preview,OperatorDocumentStore.Kind.PREVIEW,keys,1024*1024);var input=document.openStream()) {
                rows=List.copyOf(new PreviewCodec().read(input,1024*1024).rows().keySet());assertEquals(4,rows.size());
            }
            choices(choices,fixture,rows,previewHash,false);
            var invalid=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());
            assertEquals(2,invalid.code());assertFalse(Files.exists(plan));assertFalse(Files.exists(operator.workspace));assertTarget(fixture,false);
            choices(choices,fixture,rows,previewHash,true);
            var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());assertEquals(0,decided.code(),decided.error());
            var decision=json.readTree(decided.output());assertEquals(2,decision.at("/actions/SKIP_EXCLUDE").asInt());assertEquals(1,decision.at("/actions/SKIP_REUSE").asInt());assertEquals(1,decision.at("/actions/INSERT_NEW").asInt());assertTarget(fixture,false);
            var applied=operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",decision.get("planHash").asText());assertEquals(0,applied.code(),applied.error());
            var result=json.readTree(applied.output());assertEquals("COMMITTED",result.get("outcome").asText());assertTarget(fixture,true);
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray())) {
                var recovered=new RunRecovery().load(operator.workspace.resolve("runs").resolve(result.get("runId").asText()).resolve("journal.odtj"),keys);
                assertEquals(RunState.COMMITTED,recovered.state());assertEquals(4,recovered.decisions().size());assertEquals(2,recovered.allocations().size());assertEquals(2,recovered.mappings().size());assertEquals(2,recovered.afterImages().size());
                var reused=recovered.mappings().values().stream().filter(mapping->mapping.source().table().equals(fixture.table("_SP"))).findFirst().orElseThrow();assertEquals(MappingState.REUSED,reused.state());assertEquals("1",reused.source().key().values().getFirst().value());assertEquals("90",reused.target().key().values().getFirst().value());
                assertTrue(recovered.mappings().keySet().stream().noneMatch(id->id.key().values().getFirst().value().equals("2")||id.key().values().getFirst().value().equals("22")));
            }
            assertEquals(100,next(fixture,"_PQ"));assertEquals(101,next(fixture,"_CQ"));assertFalse(applied.output().contains("incoming-child"));assertFalse(invalid.error().contains("excluded-parent"));
        }
    }
    private void choices(Path path,OracleTestFixture fixture,List<SourceRowId> rows,String hash,boolean excludeChild)throws Exception {
        var lines=new StringBuilder(json.writeValueAsString(Map.of("formatVersion",1,"revision",excludeChild?2:1,"previewHash",hash))).append('\n');int number=0;
        for(var row:rows) {
            boolean parent=row.table().equals(fixture.table("_SP"));String id=row.key().values().getFirst().value();String action=parent?(id.equals("1")?"SKIP_REUSE":"SKIP_EXCLUDE"):(id.equals("11")||!excludeChild?"INSERT_NEW":"SKIP_EXCLUDE");Integer candidate=parent&&id.equals("1")?1:null;
            lines.append("{\"rowNumber\":").append(++number).append(",\"action\":\"").append(action).append("\",\"candidateNumber\":").append(candidate).append(",\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n");
        }
        Files.writeString(path,lines);
    }
    private static void assertTarget(OracleTestFixture fixture,boolean applied)throws Exception {
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT ID,CODE,NOTE FROM "+q(fixture,"_TP")+" ORDER BY ID")) {
            assertTrue(rows.next());assertEquals(90,rows.getInt(1));assertEquals("shared-code",rows.getString(2));assertEquals("keep-parent",rows.getString(3));assertTrue(rows.next());assertEquals(99,rows.getInt(1));assertEquals("sentinel-code",rows.getString(2));assertEquals("sentinel-parent",rows.getString(3));assertFalse(rows.next());
        }
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT ID,P_ID,NOTE FROM "+q(fixture,"_TC")+" ORDER BY ID")) {
            if(applied){assertTrue(rows.next());assertEquals(100,rows.getInt(1));assertEquals(90,rows.getInt(2));assertEquals("incoming-child",rows.getString(3));}assertTrue(rows.next());assertEquals(999,rows.getInt(1));assertEquals(99,rows.getInt(2));assertEquals("sentinel-child",rows.getString(3));assertFalse(rows.next());
        }
    }
    private static int next(OracleTestFixture fixture,String suffix)throws Exception {try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT "+q(fixture,suffix)+".NEXTVAL FROM DUAL")){assertTrue(rows.next());return rows.getInt(1);}}
    private static ColumnRule number(String name){return new ColumnRule(name,OracleType.NUMBER,false,true,false,false);}
    private static ColumnRule text(String name){return new ColumnRule(name,OracleType.VARCHAR2,false,true,false,false);}
    private static String q(OracleTestFixture fixture,String suffix){return fixture.qualified(fixture.table(suffix));}
}
