package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import datatransfer.archive.Pkcs12KeyProvider;
import datatransfer.model.*;
import datatransfer.oracle.OracleTestFixture;
import datatransfer.recovery.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer gerçek paket sürecinde commit yanıtını TCP üzerinden kaybettirir.
 * Şifreli Oracle trafiği açılmaz. Süreç öldürülmez ve sunucu ayarı değiştirilmez.
 * Kesintisiz kontrolü, bağımsız hedef okumasını, gerçek ID/FK eşlemesini ve tekrar engelini sınar.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class PortableCommitResponseIT {
    @TempDir Path directory;
    @ParameterizedTest @ValueSource(booleans={false,true})
    void recordsKnownCommitOrUnknownCommitAccordingToTheRealWireReply(boolean loseReply)throws Exception {
        String launcher=System.getProperty("odt.test.launcher");assertNotNull(launcher);assertTrue(Files.isRegularFile(Path.of(launcher)));
        Path distribution=Path.of(System.getProperty("odt.portable.path")).toAbsolutePath().normalize();var json=new ObjectMapper();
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
            var profile=new Profile(1,"wire-commit-response",tables,List.of(new RootSelection(fixture.table("_PS"),List.of(new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"1")))),List.of(List.of("children")))),List.of(relation),TransferLimits.defaults());
            Path selected=directory.resolve("profile.json"),archive=directory.resolve("source.odtp"),preview=directory.resolve("preview.odto"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odto");json.writeValue(selected.toFile(),profile);
            assertEquals(0,operator.run(true,"export","--config",operator.config.toString(),"--profile",selected.toString(),"--output",archive.toString()).code());
            var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,scanned.code(),scanned.error());
            Files.writeString(choices,json.writeValueAsString(Map.of("formatVersion",1,"revision",1,"previewHash",json.readTree(scanned.output()).get("previewHash").asText()))+"\n"
                +"{\"rowNumber\":1,\"action\":\"INSERT_NEW\",\"candidateNumber\":null,\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n"
                +"{\"rowNumber\":2,\"action\":\"INSERT_NEW\",\"candidateNumber\":null,\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n");
            var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());assertEquals(0,decided.code(),decided.error());String hash=json.readTree(decided.output()).get("planHash").asText();
            var configuration=new OperatorConfigLoader().read(operator.config);assertEquals(OracleTransport.TCP,configuration.target().transport());
            try(var proxy=CommitReplyProxy.open(configuration.target().host(),configuration.target().port())) {
                var altered=(ObjectNode)json.readTree(operator.config.toFile());var target=(ObjectNode)altered.get("target");target.put("host","127.0.0.1");target.put("port",proxy.port());Path proxied=directory.resolve("proxied.json");json.writeValue(proxied.toFile(),altered);
                if(loseReply) {
                    try(var entry=CommitEntryPause.listen()) {
                        var process=operator.startInstrumented(distribution,entry.address(),"apply","--config",proxied.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash);
                        try {
                            entry.resumeAtCommit(process,proxy::holdReplies);proxy.awaitHeld(Duration.ofSeconds(10));assertTrue(process.isAlive());
                            awaitCommitted(fixture);assertTarget(fixture);assertTrue(process.isAlive());assertTrue(proxy.heldBytes()>0);
                            proxy.disconnect();assertTrue(process.waitFor(20,TimeUnit.SECONDS),"Süreç gerçek bağlantı hatasından sonra kapanmadı.");assertEquals(4,process.exitValue());
                        }finally{if(process.isAlive()){process.destroyForcibly();assertTrue(process.waitFor(15,TimeUnit.SECONDS));}}
                    }
                }else {
                    var result=operator.run(true,"apply","--config",proxied.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash);assertEquals(0,result.code(),result.error());assertEquals("COMMITTED",json.readTree(result.output()).get("outcome").asText());assertEquals(0,proxy.heldBytes());
                }
                assertEquals(1,proxy.connections());
            }
            assertTarget(fixture);Path run;
            try(var runs=Files.list(operator.workspace.resolve("runs"))){var entries=runs.filter(Files::isDirectory).toList();assertEquals(1,entries.size());run=entries.getFirst();}
            Path journal=run.resolve("journal.odtj");byte[] evidence=Files.readAllBytes(journal);RunState expected=loseReply?RunState.COMMIT_UNKNOWN:RunState.COMMITTED;
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray())) {
                var recovered=new RunRecovery().load(journal,keys);assertEquals(expected,recovered.recordedState());assertEquals(expected,recovered.state());assertEquals(2,recovered.allocations().size());assertEquals(2,recovered.mappings().size());assertEquals(2,recovered.afterImages().size());
                var parentMapping=recovered.mappings().values().stream().filter(mapping->mapping.source().table().equals(fixture.table("_PS"))).findFirst().orElseThrow();assertEquals("100",parentMapping.target().key().values().getFirst().value());
            }
            var report=operator.run(false,"report","--config",operator.config.toString(),"--journal",journal.toString());assertEquals(loseReply?4:0,report.code());assertEquals(expected.name(),json.readTree(report.output()).get("state").asText());
            var observed=operator.run(true,"reconcile","--config",operator.config.toString(),"--journal",journal.toString());assertEquals(loseReply?4:0,observed.code());assertEquals("OBSERVED_AFTER",json.readTree(observed.output()).get("observation").asText());assertFalse(json.readTree(observed.output()).get("commitProvenByObservation").asBoolean());
            assertEquals(3,operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash).code());assertTarget(fixture);
            if(loseReply)assertEquals(2,operator.run(false,"cleanup","--config",operator.config.toString(),"--runs",run.getFileName().toString()).code());assertArrayEquals(evidence,Files.readAllBytes(journal));
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT "+q(fixture,"_PQ")+".NEXTVAL FROM DUAL")){assertTrue(rows.next());assertEquals(101,rows.getInt(1));}
        }
    }
    private static void awaitCommitted(OracleTestFixture fixture)throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(System.nanoTime()<deadline) {
            try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q(fixture,"_PT")+" WHERE ID=100")){query.setQueryTimeout(2);try(var rows=query.executeQuery()){assertTrue(rows.next());if(rows.getInt(1)==1)return;}}
            Thread.sleep(25);
        }
        fail("Bekletilen yanıt sırasında bağımsız oturum yeni hedefi görmedi.");
    }
    private static void assertTarget(OracleTestFixture fixture)throws Exception {
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT p.ID,p.VALUE_NUM,c.LINE_NO FROM "+q(fixture,"_PT")+" p JOIN "+q(fixture,"_CT")+" c ON c.P_ID=p.ID ORDER BY p.ID")) {
            assertTrue(rows.next());assertEquals(0,rows.getInt(1));assertEquals(-1,rows.getInt(2));assertEquals(77,rows.getInt(3));assertTrue(rows.next());assertEquals(100,rows.getInt(1));assertEquals(7,rows.getInt(2));assertEquals(1,rows.getInt(3));assertFalse(rows.next());
        }
        for(String suffix:List.of("_PT","_CT"))try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT COUNT(*) FROM "+q(fixture,suffix))){assertTrue(rows.next());assertEquals(2,rows.getInt(1));}
    }
    private static ColumnRule number(String name){return new ColumnRule(name,OracleType.NUMBER,false,true,false,false);}
    private static String q(OracleTestFixture fixture,String suffix){return fixture.qualified(fixture.table(suffix));}
}
