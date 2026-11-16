package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.archive.Pkcs12KeyProvider;
import datatransfer.model.*;
import datatransfer.oracle.OracleTestFixture;
import datatransfer.recovery.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer paket sürecini gerçek JDBC commit sınırında fiziksel sonlandırır.
 * Hedef, şifreli günlük, ID/FK eşlemesi ve tekrar engelini bağımsız denetler. Ürün koduna kanca eklemez.
 * Yalnız Windows test sürecini ve rastgele fixture nesnelerini kullanır. Ağ kesintisi testi değildir.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class PortableProcessCutIT {
    @TempDir Path directory;
    @ParameterizedTest @EnumSource(ProcessCommitCut.Boundary.class)
    void preservesUnknownCommitEvidenceAndReplayClaimAfterARealProcessKill(ProcessCommitCut.Boundary boundary)throws Exception {
        Path distribution=Path.of(System.getProperty("odt.portable.path","target/portable-development-4")).toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(distribution.resolve("runtime/bin/java.exe")));var json=new ObjectMapper();
        try(var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            String parent="ID NUMBER PRIMARY KEY,VALUE_NUM NUMBER NOT NULL";
            fixture.createTable("_PS",parent);fixture.createTableWithImmediateSegments("_PT",parent);fixture.createSequence("_PQ");
            for(String side:List.of("S","T"))fixture.createTableWithImmediateSegments("_C"+side,"P_ID NUMBER NOT NULL,LINE_NO NUMBER NOT NULL,PRIMARY KEY(P_ID,LINE_NO),FOREIGN KEY(P_ID) REFERENCES "+q(fixture,"_P"+side)+"(ID)");
            fixture.execute("INSERT INTO "+q(fixture,"_PS")+" VALUES(1,7)");fixture.execute("INSERT INTO "+q(fixture,"_CS")+" VALUES(1,1)");
            fixture.execute("INSERT INTO "+q(fixture,"_PT")+" VALUES(0,-1)");fixture.execute("INSERT INTO "+q(fixture,"_CT")+" VALUES(0,77)");fixture.connection().commit();
            for(String suffix:List.of("_PS","_PT","_CS","_CT"))fixture.awaitFlashbackReady(suffix);
            var tables=List.of(new TableProfile(fixture.table("_PS"),fixture.table("_PT"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(number("ID"),number("VALUE_NUM")),List.of(),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_PQ"))),
                new TableProfile(fixture.table("_CS"),fixture.table("_CT"),new StableKey(KeyKind.PRIMARY_KEY,List.of("P_ID","LINE_NO")),List.of(number("P_ID"),number("LINE_NO")),List.of(),new IdStrategy(IdStrategyType.COMPOSITE,null)));
            var relation=new Relation("children",fixture.table("_PS"),List.of("ID"),fixture.table("_CS"),List.of("P_ID"),RelationDirection.PARENT_TO_CHILD);
            var profile=new Profile(1,"physical-process-cut",tables,List.of(new RootSelection(fixture.table("_PS"),List.of(new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"1")))),List.of(List.of("children")))),List.of(relation),TransferLimits.defaults());
            Path selected=directory.resolve("profile.json"),archive=directory.resolve("source.odtp"),preview=directory.resolve("preview.odto"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odto");json.writeValue(selected.toFile(),profile);
            assertEquals(0,operator.run(true,"export","--config",operator.config.toString(),"--profile",selected.toString(),"--output",archive.toString()).code());
            var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,scanned.code(),scanned.error());
            Files.writeString(choices,json.writeValueAsString(Map.of("formatVersion",1,"revision",1,"previewHash",json.readTree(scanned.output()).get("previewHash").asText()))+"\n"
                +"{\"rowNumber\":1,\"action\":\"INSERT_NEW\",\"candidateNumber\":null,\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n"
                +"{\"rowNumber\":2,\"action\":\"INSERT_NEW\",\"candidateNumber\":null,\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n");
            var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());assertEquals(0,decided.code(),decided.error());String hash=json.readTree(decided.output()).get("planHash").asText();
            try(var cut=ProcessCommitCut.listen()) {
                var process=operator.startInstrumented(distribution,cut.address(),"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash);
                try {cut.killAt(process,boundary);assertFalse(process.isAlive());assertNotEquals(0,process.exitValue());}
                finally {if(process.isAlive())process.destroyForcibly().waitFor();}
            }
            Path run;
            try(var runs=Files.list(operator.workspace.resolve("runs"))){var entries=runs.filter(Files::isDirectory).toList();assertEquals(1,entries.size());run=entries.getFirst();}
            Path journal=run.resolve("journal.odtj");UUID runId=UUID.fromString(run.getFileName().toString());byte[] evidence=Files.readAllBytes(journal);
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray())) {
                var recovered=new RunRecovery().load(journal,keys);assertEquals(RunState.READY_TO_COMMIT,recovered.recordedState());assertEquals(RunState.COMMIT_UNKNOWN,recovered.state());
                assertEquals(2,recovered.allocations().size());assertEquals(2,recovered.mappings().size());assertEquals(2,recovered.afterImages().size());
                var mapped=recovered.mappings().values().stream().filter(row->row.source().table().equals(fixture.table("_PS"))).findFirst().orElseThrow();assertEquals("100",mapped.target().key().values().getFirst().value());
            }
            boolean committed=boundary==ProcessCommitCut.Boundary.AFTER_REPLY;assertTarget(fixture,committed);
            var report=operator.run(false,"report","--config",operator.config.toString(),"--journal",journal.toString());assertEquals(4,report.code());assertEquals("COMMIT_UNKNOWN",json.readTree(report.output()).get("state").asText());
            var reconciled=operator.run(true,"reconcile","--config",operator.config.toString(),"--journal",journal.toString());assertEquals(4,reconciled.code());assertEquals(committed?"OBSERVED_AFTER":"OBSERVED_BEFORE",json.readTree(reconciled.output()).get("observation").asText());assertFalse(json.readTree(reconciled.output()).get("commitProvenByObservation").asBoolean());
            assertEquals(3,operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash).code());assertTarget(fixture,committed);
            assertEquals(2,operator.run(false,"cleanup","--config",operator.config.toString(),"--runs",runId.toString()).code());assertArrayEquals(evidence,Files.readAllBytes(journal));
            Path backup=directory.resolve("journal-backup.odtj");Files.copy(journal,backup);assertTrue(journal.toAbsolutePath().normalize().startsWith(operator.workspace.toAbsolutePath().normalize()));Files.delete(journal);
            assertEquals(2,operator.run(false,"report","--config",operator.config.toString(),"--journal",journal.toString()).code());
            assertEquals(3,operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash).code());
            assertEquals(2,operator.run(false,"cleanup","--config",operator.config.toString(),"--runs",runId.toString()).code());assertTrue(Files.exists(operator.operatorStore));assertArrayEquals(evidence,Files.readAllBytes(backup));assertTarget(fixture,committed);
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT "+q(fixture,"_PQ")+".NEXTVAL FROM DUAL")){assertTrue(rows.next());assertEquals(101,rows.getInt(1));}
            try(var runs=Files.list(operator.workspace.resolve("runs"))){assertEquals(1,runs.filter(Files::isDirectory).count());}
        }
    }
    private static void assertTarget(OracleTestFixture fixture,boolean committed)throws Exception {
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT p.ID,p.VALUE_NUM,c.LINE_NO FROM "+q(fixture,"_PT")+" p JOIN "+q(fixture,"_CT")+" c ON c.P_ID=p.ID ORDER BY p.ID")) {
            assertTrue(rows.next());assertEquals(0,rows.getInt(1));assertEquals(-1,rows.getInt(2));assertEquals(77,rows.getInt(3));
            if(committed){assertTrue(rows.next());assertEquals(100,rows.getInt(1));assertEquals(7,rows.getInt(2));assertEquals(1,rows.getInt(3));}assertFalse(rows.next());
        }
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT COUNT(*) FROM "+q(fixture,"_PT"))){assertTrue(rows.next());assertEquals(committed?2:1,rows.getInt(1));}
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT COUNT(*) FROM "+q(fixture,"_CT"))){assertTrue(rows.next());assertEquals(committed?2:1,rows.getInt(1));}
    }
    private static ColumnRule number(String name){return new ColumnRule(name,OracleType.NUMBER,false,true,false,false);}
    private static String q(OracleTestFixture fixture,String suffix){return fixture.qualified(fixture.table(suffix));}
}
