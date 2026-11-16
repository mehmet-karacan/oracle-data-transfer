package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.archive.*;
import datatransfer.decision.*;
import datatransfer.execution.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.recovery.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer gerçek commit yanıtı kaybolduğunda operatör raporu, uzlaştırma ve tekrar korumasını sınar.
 * Yanıt kaybını JDBC sınırında enjekte eder. Fiziksel ağ kesintisi veya süreç öldürme testi değildir.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class OperatorUnknownCommitIT {
    @TempDir Path directory;
    @Test void reportsAndReconcilesUnknownCommitWithoutReapplyingOrDeletingEvidence()throws Exception {
        var json=new ObjectMapper();
        try(var fixture=new OracleTestFixture();var target=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            String ddl="ID NUMBER PRIMARY KEY,VALUE_NUM NUMBER NOT NULL";
            fixture.createTable("_US",ddl);fixture.createTableWithImmediateSegments("_UT",ddl);
            String targetTable=fixture.qualified(fixture.table("_UT"));
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_US"))+" VALUES(1,7)");
            fixture.execute("INSERT INTO "+targetTable+" VALUES(0,-1)");fixture.connection().commit();fixture.awaitFlashbackReady("_US");fixture.awaitFlashbackReady("_UT");
            var table=new TableProfile(fixture.table("_US"),fixture.table("_UT"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),
                List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,true),new ColumnRule("VALUE_NUM",OracleType.NUMBER,false,true,false,false)),List.of(),new IdStrategy(IdStrategyType.PRESERVE,null));
            var profile=new Profile(1,"unknown-commit",List.of(table),List.of(new RootSelection(table.table(),List.of(
                new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"1")))),List.of())),List.of(),TransferLimits.defaults());
            Path selection=directory.resolve("profile.json"),archive=directory.resolve("package.odt"),preview=directory.resolve("preview.odt"),choices=directory.resolve("choices.ndjson"),planFile=directory.resolve("plan.odt");
            json.writeValue(selection.toFile(),profile);
            assertEquals(0,operator.run(true,"export","--config",operator.config.toString(),"--profile",selection.toString(),"--output",archive.toString()).code());
            var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,scanned.code());
            Files.writeString(choices,"{\"formatVersion\":1,\"revision\":1,\"previewHash\":\""+json.readTree(scanned.output()).path("previewHash").asText()+"\"}\n"
                +"{\"rowNumber\":1,\"action\":\"INSERT_PRESERVE\",\"candidateNumber\":null,\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n");
            var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",planFile.toString());assertEquals(0,decided.code());
            String planHash=json.readTree(decided.output()).path("planHash").asText();Path journalPath;UUID runId;
            var commits=new AtomicInteger();var rollbacks=new AtomicInteger();
            var connection=(Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args)->{
                if(method.getName().equals("commit")){commits.incrementAndGet();target.connection().commit();throw new SQLException("Test response loss", "08006");}
                if(method.getName().equals("rollback"))rollbacks.incrementAndGet();
                try{return method.invoke(target.connection(),args);}catch(InvocationTargetException failure){throw failure.getCause();}
            });
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray());
                var packageKeys=new Pkcs12KeyProvider(directory.resolve("package.p12"),operator.password.toCharArray());
                var source=new PackageVerifier().verify(archive,packageKeys);
                var document=new OperatorDocumentStore().open(planFile,OperatorDocumentStore.Kind.PLAN,keys,1_048_576);var input=document.openStream()) {
                var inputs=new PlanDocumentCodec().read(input,1_048_576);var plan=new DecisionPlanner().build(inputs.preview(),inputs.decisions(),profile,source);
                var binding=RunBinding.from(UUID.randomUUID(),plan);runId=binding.runId();var workspace=OperatorWorkspace.openOrCreate(operator.workspace);
                try(var guard=LocalRunGuard.acquire(workspace.claims(),binding)) {
                    journalPath=workspace.createRun(runId).journal();
                    try(var journal=EncryptedRunJournal.create(journalPath,binding,keys.recipient("operator"),keys.signing("operator-signer"))) {
                        var result=new ApplyEngine().apply(new OracleSession(connection),plan,source,journal,guard);
                        assertEquals(ApplyOutcome.COMMIT_UNKNOWN,result.outcome());assertTrue(result.journalRecorded());
                    }
                }
            }
            assertEquals(1,commits.get());assertEquals(0,rollbacks.get());byte[] evidence=Files.readAllBytes(journalPath);
            var reported=operator.run(false,"report","--config",operator.config.toString(),"--journal",journalPath.toString());
            assertEquals(4,reported.code());assertEquals("COMMIT_UNKNOWN",json.readTree(reported.output()).path("state").asText());assertFalse(json.readTree(reported.output()).path("reapplyAllowed").asBoolean());
            var reconciled=operator.run(true,"reconcile","--config",operator.config.toString(),"--journal",journalPath.toString());
            assertEquals(4,reconciled.code());assertEquals("OBSERVED_AFTER",json.readTree(reconciled.output()).path("observation").asText());
            assertFalse(json.readTree(reconciled.output()).path("commitProvenByObservation").asBoolean());
            assertEquals(3,operator.run(false,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",planFile.toString(),"--confirm-plan",planHash).code());
            assertNotEquals(0,operator.run(false,"cleanup","--config",operator.config.toString(),"--runs",runId.toString()).code());
            assertArrayEquals(evidence,Files.readAllBytes(journalPath));assertTrue(Files.exists(operator.operatorStore));
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT ID,VALUE_NUM FROM "+targetTable+" ORDER BY ID")) {
                assertTrue(rows.next());assertEquals(0,rows.getInt(1));assertEquals(-1,rows.getInt(2));
                assertTrue(rows.next());assertEquals(1,rows.getInt(1));assertEquals(7,rows.getInt(2));assertFalse(rows.next());
            }
        }
    }
}
