package datatransfer.cli;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer trigger incelemesini gerçek izole Oracle nesneleriyle sınar.
 * Eksik ve eski onayın yazımı engellediğini, açık onayın şifreli plana taşındığını doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class TriggerApprovalOperatorIT {
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();

    @Test void explicitReviewBindsApprovalToPackageAndCurrentTargetAndApplyRejectsChangedTrigger()throws Exception {
        try(var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            fixture.createTable("_TS","ID NUMBER PRIMARY KEY,NOTE VARCHAR2(100 CHAR)");
            fixture.createTableWithImmediateSegments("_TT","ID NUMBER PRIMARY KEY,NOTE VARCHAR2(100 CHAR)");
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_TS"))+" VALUES(1,'private-row-value')");fixture.connection().commit();
            String trigger="BEFORE INSERT ON "+fixture.qualified(fixture.table("_TT"))+" FOR EACH ROW BEGIN NULL; END;";
            fixture.createTrigger("_TR",trigger);fixture.awaitFlashbackReady("_TS");fixture.awaitFlashbackReady("_TT");
            var table=new TableProfile(fixture.table("_TS"),fixture.table("_TT"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),
                List.of(OracleTestFixture.column("ID",OracleType.NUMBER,false,true),OracleTestFixture.column("NOTE",OracleType.VARCHAR2,true,false)),List.of(),new IdStrategy(IdStrategyType.PRESERVE,null));
            Path profile=directory.resolve("profile.json"),archive=directory.resolve("package.odt"),preview=directory.resolve("preview.odt"),approval=directory.resolve("approval.json");
            json.writeValue(profile.toFile(),fixture.profile(List.of(table),List.of()));
            assertEquals(0,operator.run(true,"export","--config",operator.config.toString(),"--profile",profile.toString(),"--output",archive.toString()).code());
            var review=operator.run(true,"review-triggers","--config",operator.config.toString(),"--package",archive.toString());
            assertEquals(0,review.code(),review.error());assertFalse(review.output().contains("private-row-value"));
            JsonNode reviewed=json.readTree(review.output());assertEquals(1,reviewed.path("triggers").size());
            var item=reviewed.path("triggers").get(0);assertEquals(fixture.table("_TR").name(),item.path("name").asText());
            assertTrue(item.path("body").asText().contains("BEGIN NULL; END;"));assertTrue(item.path("enabled").asBoolean());
            assertTrue(item.path("definition").asText().contains(fixture.table("_TR").name()));
            var document=(ObjectNode)reviewed.path("approvalTemplate").deepCopy();assertTrue(document.path("approvedTriggerHashes").isEmpty());
            json.writeValue(approval.toFile(),document);
            assertEquals(2,preview(operator,archive,preview,null).code());
            assertEquals(2,preview(operator,archive,preview,approval).code());assertFalse(Files.exists(preview));
            ((ArrayNode)document.get("approvedTriggerHashes")).add(item.path("bodyHash").asText());
            for(String field:List.of("packageHash","metadataHash")) {
                var wrong=document.deepCopy();wrong.put(field,"0".repeat(64));json.writeValue(approval.toFile(),wrong);
                assertEquals(2,preview(operator,archive,preview,approval).code());assertFalse(Files.exists(preview));
            }
            var extra=document.deepCopy();((ArrayNode)extra.get("approvedTriggerHashes")).add("f".repeat(64));json.writeValue(approval.toFile(),extra);
            assertEquals(2,preview(operator,archive,preview,approval).code());
            var duplicate=document.deepCopy();((ArrayNode)duplicate.get("approvedTriggerHashes")).add(item.path("bodyHash").asText());json.writeValue(approval.toFile(),duplicate);
            assertEquals(2,preview(operator,archive,preview,approval).code());
            for(String invalid:List.of(json.writeValueAsString(document).replace("\"formatVersion\":1","\"formatVersion\":\"1\""),
                    json.writeValueAsString(document).replace("\"formatVersion\":1","\"formatVersion\":1,\"formatVersion\":1"),
                    json.writeValueAsString(document)+" {}","{\"private-input-value\":true}"," ".repeat(1_048_577))) {
                Files.writeString(approval,invalid);var rejected=preview(operator,archive,preview,approval);
                assertEquals(2,rejected.code());assertFalse(rejected.error().contains("private-input-value"));assertFalse(Files.exists(preview));
            }
            json.writeValue(approval.toFile(),document);
            var accepted=preview(operator,archive,preview,approval);assertEquals(0,accepted.code(),accepted.error());
            Path choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odt");
            Files.writeString(choices,json.writeValueAsString(Map.of("formatVersion",1,"previewHash",json.readTree(accepted.output()).path("previewHash").asText(),"revision",1))+"\n"
                +"{\"rowNumber\":1,\"action\":\"INSERT_PRESERVE\",\"candidateNumber\":null,\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n");
            var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());
            assertEquals(0,decided.code(),decided.error());
            fixture.execute("CREATE OR REPLACE TRIGGER "+fixture.qualified(fixture.table("_TR"))+" "+trigger.replace("NULL;","NULL; NULL;"));
            assertEquals(2,preview(operator,archive,directory.resolve("stale.odt"),approval).code());
            var applied=operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",json.readTree(decided.output()).path("planHash").asText());
            assertEquals(3,applied.code(),applied.error());
            try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT COUNT(*) FROM "+fixture.qualified(fixture.table("_TT")))){assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
            var refreshed=operator.run(true,"review-triggers","--config",operator.config.toString(),"--package",archive.toString());assertEquals(0,refreshed.code(),refreshed.error());
            assertNotEquals(item.path("bodyHash").asText(),json.readTree(refreshed.output()).path("triggers").get(0).path("bodyHash").asText());
            var refreshedReport=json.readTree(refreshed.output());var newApproval=(ObjectNode)refreshedReport.path("approvalTemplate").deepCopy();
            ((ArrayNode)newApproval.get("approvedTriggerHashes")).add(refreshedReport.path("triggers").get(0).path("bodyHash").asText());json.writeValue(approval.toFile(),newApproval);
            Path freshPreview=directory.resolve("fresh-preview.odt"),freshPlan=directory.resolve("fresh-plan.odt");
            var fresh=preview(operator,archive,freshPreview,approval);assertEquals(0,fresh.code(),fresh.error());
            var masked=operator.run(false,"report","--config",operator.config.toString(),"--preview",freshPreview.toString());
            assertEquals(0,masked.code(),masked.error());assertFalse(masked.output().contains("BEGIN NULL"));assertFalse(masked.output().contains("private-row-value"));
            Files.writeString(choices,json.writeValueAsString(Map.of("formatVersion",1,"previewHash",json.readTree(fresh.output()).path("previewHash").asText(),"revision",1))+"\n"
                +"{\"rowNumber\":1,\"action\":\"INSERT_PRESERVE\",\"candidateNumber\":null,\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n");
            var freshDecision=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",freshPreview.toString(),"--choices",choices.toString(),"--output",freshPlan.toString());
            assertEquals(0,freshDecision.code(),freshDecision.error());
            var committed=operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",freshPlan.toString(),"--confirm-plan",json.readTree(freshDecision.output()).path("planHash").asText());
            assertEquals(0,committed.code(),committed.error());assertEquals("COMMITTED",json.readTree(committed.output()).path("outcome").asText());
            try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT ID,NOTE FROM "+fixture.qualified(fixture.table("_TT")))){assertTrue(rows.next());assertEquals(1,rows.getInt(1));assertEquals("private-row-value",rows.getString(2));assertFalse(rows.next());}
        }
    }
    private OperatorTestEnvironment.Result preview(OperatorTestEnvironment operator,Path archive,Path output,Path approval)throws Exception {
        var args=new ArrayList<>(List.of("preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",output.toString()));
        if(approval!=null){args.add("--approved-triggers");args.add(approval.toString());}return operator.run(true,args.toArray(String[]::new));
    }
}
