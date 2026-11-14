package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.archive.*;
import datatransfer.selection.SelectionPlanner;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.execution.*;
import datatransfer.recovery.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer kayıt döngülerini gerçek deferrable FK ve tek oturumdaki INSERT işlemleriyle sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class DependencyOrderIT {
    @TempDir Path directory;
    private OracleTestFixture fixture;
    private OracleSession session;
    private VerifiedPackage verified;
    private ExecutionPlan plan;
    @AfterEach void cleanup()throws Exception {try{if(verified!=null)verified.close();}finally{if(fixture!=null)fixture.close();}}
    @Test void supportsPreallocatedCycleByDeferringOnlyItsExistingForeignKey()throws Exception {
        setup(true,false,true);var order=new DependencyOrder().order(plan);assertEquals(1,order.groups().size());assertTrue(order.groups().getFirst().cyclic());
        assertEquals(2,order.groups().getFirst().rows().size());assertEquals(1,order.deferredConstraints().size());
        var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,store);for(var id:plan.rows().keySet())allocator.allocate(id);
        var rewriter=new ReferenceRewriter();var writer=new OracleInsertWriter(session);var deferral=new ConstraintDeferral(session,order);deferral.defer();
        for(var group:order.groups())for(var id:group.rows())writer.insert(rewriter.rewrite(verified.readRow(id),store),store,verified);
        deferral.validate();
        try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_T")+" c JOIN "+q("_T")+" p ON c.P_ID=p.ID");var result=query.executeQuery()) {assertTrue(result.next());assertEquals(2,result.getInt(1));}
        var first=plan.rows().keySet().stream().filter(id->id.key().values().getFirst().value().equals("1")).findFirst().orElseThrow();
        var second=plan.rows().keySet().stream().filter(id->id.key().values().getFirst().value().equals("2")).findFirst().orElseThrow();
        assertEquals(store.require(second).target().key().values().getFirst().value(),store.require(first).referenceValues().get("P_ID").value());
    }
    @Test void rejectsImmediateForeignKeyCycleBeforeAllocation()throws Exception {
        setup(false,false,true);var failure=assertThrows(PlanValidationException.class,()->new DependencyOrder().order(plan));
        assertTrue(failure.issues().stream().anyMatch(i->i.code().equals("CYCLE_NOT_DEFERRABLE")));
    }
    @Test void rejectsIdentityCycleWhoseActualKeysRequireInsert()throws Exception {
        setup(true,true,true);var failure=assertThrows(PlanValidationException.class,()->new DependencyOrder().order(plan));
        assertTrue(failure.issues().stream().anyMatch(i->i.code().equals("CYCLE_GENERATED_KEY")));
    }
    @Test void rejectsCycleThroughGeneratedUniqueReferenceEvenWhenIdsArePreallocated()throws Exception {
        setup(true,false,true,true);var failure=assertThrows(PlanValidationException.class,()->new DependencyOrder().order(plan));
        assertTrue(failure.issues().stream().anyMatch(i->i.code().equals("CYCLE_GENERATED_KEY")));
    }
    @Test void selfReferencingTableWithoutRowCycleUsesParentFirstOrder()throws Exception {
        setup(false,false,false);var order=new DependencyOrder().order(plan);assertEquals(2,order.groups().size());assertTrue(order.groups().stream().noneMatch(OperationGroup::cyclic));
        assertTrue(order.deferredConstraints().isEmpty());assertEquals("1",order.groups().getFirst().rows().getFirst().key().values().getFirst().value());
        var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,store);for(var id:plan.rows().keySet())allocator.allocate(id);
        var rewriter=new ReferenceRewriter();var writer=new OracleInsertWriter(session);
        for(var group:order.groups())for(var id:group.rows())writer.insert(rewriter.rewrite(verified.readRow(id),store),store,verified);
        assertEquals(2,store.snapshot().size());
    }
    @Test void immediateValidationRejectsAnUnresolvedDeferredReference()throws Exception {
        setup(true,false,true);var deferral=new ConstraintDeferral(session,new DependencyOrder().order(plan));deferral.defer();
        fixture.execute("INSERT INTO "+q("_T")+" VALUES(9001,9002)");
        var failure=assertThrows(java.sql.SQLException.class,deferral::validate);assertEquals(2291,failure.getErrorCode());
    }
    @Test void applyEngineCommitsTheDeferredCycleAfterFinalValidation()throws Exception {
        setup(true,false,true);apply();
        try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_T")+" C JOIN "+q("_T")+" P ON C.P_ID=P.ID");var result=query.executeQuery()){assertTrue(result.next());assertEquals(2,result.getInt(1));}
    }
    @Test void applyEngineWaitsForRealIdentityBeforeWritingItsChild()throws Exception {
        setup(false,true,false);apply();
        try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_T")+" C JOIN "+q("_T")+" P ON C.P_ID=P.ID WHERE P.P_ID IS NULL AND P.ID>=100");var result=query.executeQuery()){assertTrue(result.next());assertEquals(1,result.getInt(1));}
    }
    private void apply()throws Exception {
        var binding=RunBinding.from(UUID.randomUUID(),plan);var keys=new ArchiveTestKeys();
        try(var target=new OracleTestFixture();var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);
            var journal=EncryptedRunJournal.create(directory.resolve("cycle.odtj"),binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var result=new ApplyEngine().apply(new OracleSession(target.connection()),plan,verified,journal,guard);
            assertEquals(ApplyOutcome.COMMITTED,result.outcome(),result.failureCode());assertTrue(result.journalRecorded());assertEquals(RunState.COMMITTED,journal.state());
        }
    }
    private void setup(boolean deferrable,boolean identity,boolean cycle)throws Exception {
        setup(deferrable,identity,cycle,false);
    }
    private void setup(boolean deferrable,boolean identity,boolean cycle,boolean generatedReference)throws Exception {
        fixture=new OracleTestFixture();session=new OracleSession(fixture.connection());
        if(generatedReference)fixture.createSequence("_ASQ");String referenced=generatedReference?"ALT":"ID";
        fixture.createTable("_S","ID NUMBER PRIMARY KEY,"+(generatedReference?"ALT NUMBER NOT NULL UNIQUE,":"")+"P_ID NUMBER,FOREIGN KEY(P_ID) REFERENCES "+q("_S")+"("+referenced+") DEFERRABLE INITIALLY DEFERRED");
        fixture.createTableWithImmediateSegments("_T","ID NUMBER "+(identity?"GENERATED ALWAYS AS IDENTITY (START WITH 100) ":"")+"PRIMARY KEY,"+(generatedReference?"ALT NUMBER DEFAULT "+q("_ASQ")+".NEXTVAL NOT NULL UNIQUE,":"")+"P_ID NUMBER,FOREIGN KEY(P_ID) REFERENCES "+q("_T")+"("+referenced+") "+(deferrable?"DEFERRABLE INITIALLY IMMEDIATE":"NOT DEFERRABLE"));
        fixture.createSequence("_SQ");fixture.execute("INSERT INTO "+q("_S")+" VALUES("+(generatedReference?"1,11,22":"1,"+(cycle?"2":"NULL"))+")");fixture.execute("INSERT INTO "+q("_S")+" VALUES("+(generatedReference?"2,22,11":"2,1")+")");fixture.connection().commit();
        fixture.awaitFlashbackReady("_S");fixture.awaitFlashbackReady("_T");
        var columns=new ArrayList<>(List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,false),new ColumnRule("P_ID",OracleType.NUMBER,true,true,false,false)));
        if(generatedReference)columns.add(new ColumnRule("ALT",OracleType.NUMBER,false,true,false,false,null,true));
        var table=new TableProfile(fixture.table("_S"),fixture.table("_T"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),columns,List.of(),
            new IdStrategy(identity?IdStrategyType.IDENTITY_OR_TRIGGER:IdStrategyType.SEQUENCE,identity?null:fixture.table("_SQ")));
        var profile=new Profile(1,"cycle-order",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())),List.of(),TransferLimits.defaults());
        var keys=new ArchiveTestKeys();var path=directory.resolve("cycle.odtp");
        try(var selection=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),path);}
        verified=new PackageVerifier().verify(path,keys);var preview=new ConflictScanner().preview(session,verified,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));
        var decisions=preview.rows().keySet().stream().map(id->new RowDecision(id,DecisionAction.INSERT_NEW,null,Set.of(),Set.of())).toList();
        plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,decisions),profile,verified);
    }
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
}
