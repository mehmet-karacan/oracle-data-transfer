package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.archive.*;
import datatransfer.conflict.*;
import datatransfer.model.*;
import datatransfer.oracle.OracleTestFixture;
import datatransfer.recovery.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer komutunun geçerli imzalı fakat farklı hedef kimliğine bağlı planı uygulamadığını sınar.
 * Gerçek Oracle bağlantısı kullanır. İkinci veritabanı yerine önizlemede açık test kimliği oluşturur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OperatorTargetIdentityIT {
    @TempDir Path directory;
    @Test void rejectsAConfirmedPlanBoundToAnotherDatabaseAndPreservesTargetAndClaim()throws Exception {
        var json=new ObjectMapper();
        try(var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            String ddl="ID NUMBER PRIMARY KEY,NOTE VARCHAR2(40 CHAR) NOT NULL";
            fixture.createTable("_IS",ddl);fixture.createTable("_IT",ddl);
            String sourceTable=fixture.qualified(fixture.table("_IS")),targetTable=fixture.qualified(fixture.table("_IT"));
            fixture.execute("INSERT INTO "+sourceTable+" VALUES(1,'identity-source-private')");
            fixture.execute("INSERT INTO "+targetTable+" VALUES(1,'identity-target-private')");fixture.connection().commit();
            fixture.awaitFlashbackReady("_IS");fixture.awaitFlashbackReady("_IT");
            var table=new TableProfile(fixture.table("_IS"),fixture.table("_IT"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),
                List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,true),new ColumnRule("NOTE",OracleType.VARCHAR2,false,true,false,false)),
                List.of("ID"),new IdStrategy(IdStrategyType.PRESERVE,null));
            var profile=new Profile(1,"wrong-target-identity",List.of(table),List.of(new RootSelection(table.table(),List.of(
                new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"1")))),List.of())),List.of(),TransferLimits.defaults());
            Path selection=directory.resolve("profile.json"),archive=directory.resolve("package.odt"),previewFile=directory.resolve("preview.odt"),
                changedFile=directory.resolve("other-target-preview.odt"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odt");
            json.writeValue(selection.toFile(),profile);
            assertEquals(0,operator.run(true,"export","--config",operator.config.toString(),"--profile",selection.toString(),"--output",archive.toString()).code());
            assertEquals(0,operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",previewFile.toString()).code());
            String previewHash;
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray());
                var document=new OperatorDocumentStore().open(previewFile,OperatorDocumentStore.Kind.PREVIEW,keys,1_048_576);var input=document.openStream()) {
                var original=new PreviewCodec().read(input,1_048_576);var id=original.target().identity();
                var other=new TargetIdentity(id.dbUniqueName()+"_OTHER",id.dbName(),id.containerName(),id.serviceName(),
                    id.sessionUser(),id.currentSchema(),id.databaseMajorVersion(),id.databaseVersion(),id.driverVersion());
                var changed=PreviewTestVariants.withIdentity(original,other);previewHash=new PreviewHashes().preview(changed);
                assertNotEquals(new PreviewHashes().preview(original),previewHash);
                new OperatorDocumentStore().write(OperatorDocumentStore.Kind.PREVIEW,out->new PreviewCodec().write(changed,out,1_048_576),1_048_576,
                    keys.recipient("operator"),keys.signing("operator-signer"),changedFile);
            }
            Files.writeString(choices,"{\"formatVersion\":1,\"revision\":1,\"previewHash\":\""+previewHash+"\"}\n"
                +"{\"rowNumber\":1,\"action\":\"UPDATE\",\"candidateNumber\":1,\"updateColumns\":[\"NOTE\"],\"nullOverwriteColumns\":[]}\n");
            var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",changedFile.toString(),"--choices",choices.toString(),"--output",plan.toString());
            assertEquals(0,decided.code(),decided.error());String planHash=json.readTree(decided.output()).path("planHash").asText();
            var refused=operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",planHash);
            assertEquals(3,refused.code(),refused.error()+refused.output());var report=json.readTree(refused.output());
            assertEquals("ROLLED_BACK",report.path("outcome").asText());assertEquals("VALIDATION_FAILED",report.path("failureCode").asText());assertTrue(report.path("journalRecorded").asBoolean());
            String combined=decided.output()+decided.error()+refused.output()+refused.error();
            assertFalse(combined.contains("identity-source-private"));assertFalse(combined.contains("identity-target-private"));
            try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT ID,NOTE FROM "+targetTable)) {
                assertTrue(rows.next());assertEquals(1,rows.getInt(1));assertEquals("identity-target-private",rows.getString(2));assertFalse(rows.next());
            }
            Path journal=operator.workspace.resolve("runs").resolve(report.path("runId").asText()).resolve("journal.odtj");
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray())) {
                var recovered=new RunRecovery().load(journal,keys);assertEquals(RunState.ROLLED_BACK,recovered.state());
                assertEquals(planHash,recovered.binding().planHash());assertTrue(recovered.allocations().isEmpty());assertTrue(recovered.mappings().isEmpty());
            }
            var replay=operator.run(false,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",planHash);
            assertEquals(3,replay.code());
            try(var runs=Files.list(operator.workspace.resolve("runs"))){assertEquals(1,runs.filter(Files::isDirectory).count());}
        }
    }
}
