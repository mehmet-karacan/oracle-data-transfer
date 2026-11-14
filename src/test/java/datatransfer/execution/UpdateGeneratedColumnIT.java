package datatransfer.execution;

import datatransfer.archive.*;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.model.*;
import datatransfer.mapping.*;
import datatransfer.oracle.*;
import datatransfer.profile.ProfileLoader;
import datatransfer.recovery.*;
import datatransfer.selection.SelectionPlanner;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer UPDATE trigger audit iznini ve açık NULL üzerine yazma kararını gerçek Oracle üzerinde sınar.
 * İzin verilmeyen üretim karar aşamasında durmalıdır. Onaylı üretimin gerçek değeri günlük ve son kontrole taşınır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class UpdateGeneratedColumnIT {
    @TempDir Path directory;
    private OracleTestFixture fixture;private VerifiedPackage verified;private Profile profile;private Preview preview;private SourceRowId id;
    @AfterEach void cleanup()throws Exception {try{if(verified!=null)verified.close();}finally{if(fixture!=null)fixture.close();}}
    @Test void commitsApprovedAuditGenerationAndExplicitNullOverwrite()throws Exception {
        prepare(true);var decision=decision(Set.of("NOTE"),Set.of("NOTE"));var plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,List.of(decision)),profile,verified);
        var binding=RunBinding.from(UUID.randomUUID(),plan);var keys=new ArchiveTestKeys();
        try(var target=new OracleTestFixture();var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);
            var journal=EncryptedRunJournal.create(directory.resolve("update.odtj"),binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var result=new ApplyEngine().apply(new OracleSession(target.connection()),plan,verified,journal,guard);
            assertEquals(ApplyOutcome.COMMITTED,result.outcome(),result.failureCode());assertEquals(RunState.COMMITTED,journal.state());
        }
        try(var query=fixture.connection().prepareStatement("SELECT ID,NOTE,AUDIT_NUMBER FROM "+q("_T"));var rows=query.executeQuery()) {
            assertTrue(rows.next());assertEquals(90,rows.getInt(1));assertNull(rows.getString(2));assertEquals(6,rows.getInt(3));assertFalse(rows.next());
        }
    }
    @Test void rejectsUnmarkedAuditGenerationBeforeAnyUpdate()throws Exception {
        prepare(false);var failure=assertThrows(PlanValidationException.class,()->new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,List.of(decision(Set.of("NOTE"),Set.of("NOTE")))),profile,verified));
        assertTrue(failure.issues().stream().anyMatch(i->i.code().equals("UPDATE_GENERATED_POLICY")));assertUnchanged();
    }
    @Test void generatedAuditValueIsStrictlyCheckedAfterTheInitialWrite()throws Exception {
        prepare(true);var plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,List.of(decision(Set.of("NOTE"),Set.of("NOTE")))),profile,verified);
        var binding=RunBinding.from(UUID.randomUUID(),plan);
        assertEquals(List.of(new UpdateGeneration(fixture.table("_S"),fixture.table("_T"),Set.of("AUDIT_NUMBER"))),binding.updateGeneration());
        var stripped=new RunBinding(binding.formatVersion(),binding.runId(),binding.packageId(),binding.packageHash(),binding.profileHash(),binding.previewHash(),binding.metadataHash(),binding.decisionHash(),binding.planHash(),binding.target(),binding.decisionRevision(),binding.rowCount());
        assertThrows(IllegalArgumentException.class,()->stripped.requirePlan(plan));
        var session=new OracleSession(fixture.connection());var store=new KeyMappingStore(plan);new KeyAllocator(session,store).allocate(id);
        var row=new ReferenceRewriter().rewrite(verified.readRow(id),store);var written=new OracleUpdateWriter(session,plan).update(row,store,verified);
        assertEquals("6",written.values().get("AUDIT_NUMBER").value());var verifier=new TargetVerifier(session,plan);verifier.verify(written);
        fixture.execute("UPDATE "+q("_T")+" SET NOTE=NOTE WHERE ID=90");
        var failure=assertThrows(PlanValidationException.class,()->verifier.verify(written));
        assertTrue(failure.issues().stream().anyMatch(i->i.code().equals("TARGET_POSTIMAGE_MISMATCH")));
        fixture.connection().rollback();assertUnchanged();
    }
    @Test void generatedColumnCannotAlsoBeAnOperatorWrittenColumn()throws Exception {
        prepare(true);var failure=assertThrows(PlanValidationException.class,()->new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,List.of(decision(Set.of("NOTE","AUDIT_NUMBER"),Set.of("NOTE")))),profile,verified));
        assertTrue(failure.issues().stream().anyMatch(i->i.code().equals("INVALID_UPDATE_COLUMN")));assertUnchanged();
    }
    @Test void nullOverwriteStillRequiresAnExplicitChoiceWithGeneratedAudit()throws Exception {
        prepare(true);var failure=assertThrows(PlanValidationException.class,()->new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,List.of(decision(Set.of("NOTE"),Set.of()))),profile,verified));
        assertTrue(failure.issues().stream().anyMatch(i->i.code().equals("NULL_OVERWRITE_REQUIRED")));assertUnchanged();
    }
    private void prepare(boolean approved)throws Exception {
        fixture=new OracleTestFixture();String columns="ID NUMBER PRIMARY KEY,CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(30 CHAR),AUDIT_NUMBER NUMBER NOT NULL";
        fixture.createTable("_S",columns);fixture.createTable("_T",columns);
        fixture.execute("INSERT INTO "+q("_S")+" VALUES(1,'same',NULL,-1)");fixture.execute("INSERT INTO "+q("_T")+" VALUES(90,'same','keep until approved',5)");fixture.connection().commit();
        fixture.createTrigger("_TRG","BEFORE UPDATE ON "+q("_T")+" FOR EACH ROW BEGIN :NEW.AUDIT_NUMBER := :OLD.AUDIT_NUMBER + 1; END;");
        fixture.awaitFlashbackReady("_S");fixture.awaitFlashbackReady("_T");
        var table=new TableProfile(fixture.table("_S"),fixture.table("_T"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),
            List.of(col("ID",OracleType.NUMBER,false),col("CODE",OracleType.VARCHAR2,false),col("NOTE",OracleType.VARCHAR2,true),col("AUDIT_NUMBER",OracleType.NUMBER,false)),List.of("CODE"),new IdStrategy(IdStrategyType.PRESERVE,null));
        profile=new Profile(1,"update-generated",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"1")))),List.of())),List.of(),TransferLimits.defaults());
        if(approved){var mapper=new ObjectMapper();ObjectNode node=mapper.valueToTree(profile);((ObjectNode)node.get("tables").get(0).get("columns").get(3)).put("targetGeneratedOnUpdate",true);profile=new ProfileLoader().parse(mapper.writeValueAsString(node));}
        var session=new OracleSession(fixture.connection());var keys=new ArchiveTestKeys();var path=directory.resolve("audit.odtp");
        try(var selected=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selected,keys.recipient("recipient"),keys.signing("sender"),path);}
        verified=new PackageVerifier().verify(path,keys);var metadata=new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET);
        var approvals=new HashSet<String>();metadata.tables().values().forEach(t->t.triggers().forEach(trigger->approvals.add(trigger.bodyHash())));
        preview=new ConflictScanner().preview(session,verified,profile,metadata,approvals);id=preview.rows().keySet().iterator().next();fixture.connection().rollback();
    }
    private RowDecision decision(Set<String> writes,Set<String> nulls){return new RowDecision(id,DecisionAction.UPDATE,preview.rows().get(id).match().candidates().getFirst().target(),writes,nulls);}
    private void assertUnchanged()throws Exception {try(var query=fixture.connection().prepareStatement("SELECT NOTE,AUDIT_NUMBER FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("keep until approved",rows.getString(1));assertEquals(5,rows.getInt(2));}}
    private ColumnRule col(String name,OracleType type,boolean nullable){return new ColumnRule(name,type,nullable,true,false,false);}
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
}
