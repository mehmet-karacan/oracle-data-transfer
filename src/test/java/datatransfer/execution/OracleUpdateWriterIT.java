package datatransfer.execution;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.archive.*;
import datatransfer.codec.*;
import datatransfer.selection.SelectionPlanner;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.mapping.*;
import datatransfer.recovery.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer güncellemesini seçilmiş kolonlar, gerçek LOB ve korunacak hedef değerleriyle sınar.
 * Yazıcının commit yapmadığını ayrı Oracle bağlantısından kontrol eder.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OracleUpdateWriterIT {
    @TempDir static Path directory;
    private OracleTestFixture fixture;
    private OracleSession session;
    private VerifiedPackage verified;
    private ExecutionPlan plan;
    private SourceRowId source;
    @BeforeAll void setup()throws Exception {
        fixture=new OracleTestFixture();session=new OracleSession(fixture.connection());
        String columns="ID NUMBER PRIMARY KEY,CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(40 CHAR),KEEP_TEXT VARCHAR2(40 CHAR),B BLOB,C CLOB,N NCLOB";
        fixture.createTable("_S",columns);fixture.createTable("_T",columns);
        fixture.execute("INSERT INTO "+q("_S")+" VALUES(1,'record','incoming','do not copy',HEXTORAW('0203'),TO_CLOB('Çağrı'),TO_NCLOB(N'İğ'))");
        fixture.execute("INSERT INTO "+q("_T")+" VALUES(90,'record','before','keep target',HEXTORAW('0001'),TO_CLOB('old'),TO_NCLOB(N'old'))");fixture.connection().commit();
        fixture.awaitFlashbackReady("_S");fixture.awaitFlashbackReady("_T");
        var rules=List.of(column("ID",OracleType.NUMBER,false),column("CODE",OracleType.VARCHAR2,false),column("NOTE",OracleType.VARCHAR2,true),column("KEEP_TEXT",OracleType.VARCHAR2,true),column("B",OracleType.BLOB,true),column("C",OracleType.CLOB,true),column("N",OracleType.NCLOB,true));
        var table=new TableProfile(fixture.table("_S"),fixture.table("_T"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),rules,List.of("CODE"),new IdStrategy(IdStrategyType.PRESERVE,null));
        var profile=new Profile(1,"update-test",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"1")))),List.of())),List.of(),TransferLimits.defaults());
        var keys=new ArchiveTestKeys();var path=directory.resolve("update.odtp");
        try(var selected=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selected,keys.recipient("recipient"),keys.signing("sender"),path);}
        verified=new PackageVerifier().verify(path,keys);var preview=new ConflictScanner().preview(session,verified,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));
        source=preview.rows().keySet().iterator().next();var target=preview.rows().get(source).match().candidates().getFirst().target();
        plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,List.of(new RowDecision(source,DecisionAction.UPDATE,target,Set.of("NOTE","B","C","N"),Set.of()))),profile,verified);
    }
    @AfterEach void rollback()throws Exception {if(fixture!=null)fixture.connection().rollback();}
    @AfterAll void cleanup()throws Exception {try{if(verified!=null)verified.close();}finally{if(fixture!=null)fixture.close();}}
    @Test void updatesOnlySelectedColumnsAndDoesNotCommit()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(source),store);
        var written=new OracleUpdateWriter(session,plan).update(row,store,verified);
        assertEquals(MappingState.WRITTEN,store.require(source).state());assertEquals("90",written.key().values().getFirst().value());assertEquals("keep target",written.values().get("KEEP_TEXT").value());
        try(var query=fixture.connection().prepareStatement("SELECT NOTE,KEEP_TEXT,B,C,N FROM "+q("_T")+" WHERE ID=90");var result=query.executeQuery()) {
            assertTrue(result.next());assertEquals("incoming",result.getString(1));assertEquals("keep target",result.getString(2));assertArrayEquals(new byte[]{2,3},result.getBytes(3));assertEquals("Çağrı",result.getString(4));assertEquals("İğ",result.getNString(5));
        }
        try(var second=new OracleTestFixture();var query=second.connection().prepareStatement("SELECT NOTE FROM "+q("_T")+" WHERE ID=90");var result=query.executeQuery()){assertTrue(result.next());assertEquals("before",result.getString(1));}
        assertThrows(IllegalStateException.class,()->new OracleUpdateWriter(session,plan).update(row,store,verified));
    }
    @Test void refusesAnOldDecisionAfterTheTargetChanges()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(source),store);fixture.execute("UPDATE "+q("_T")+" SET KEEP_TEXT='changed' WHERE ID=90");
        assertThrows(PlanValidationException.class,()->new OracleUpdateWriter(session,plan).update(row,store,verified));
        try(var query=fixture.connection().prepareStatement("SELECT NOTE FROM "+q("_T")+" WHERE ID=90");var result=query.executeQuery()){assertTrue(result.next());assertEquals("before",result.getString(1));}
    }
    @Test void refusesForgedPayloadOrUnselectedWriteColumns()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(source),store);var writer=new OracleUpdateWriter(session,plan);
        var values=new HashMap<>(row.values());values.put("NOTE",new EncodedValue(OracleType.VARCHAR2,"forged",null));
        var forged=new TargetRow(row.source(),row.table(),row.action(),values,row.writeColumns(),row.pendingColumns(),row.key(),row.referenceValues());
        assertThrows(IllegalArgumentException.class,()->writer.update(forged,store,verified));
        var writes=new HashSet<>(row.writeColumns());writes.add("KEEP_TEXT");
        var extra=new TargetRow(row.source(),row.table(),row.action(),row.values(),writes,row.pendingColumns(),row.key(),row.referenceValues());
        assertThrows(IllegalArgumentException.class,()->writer.update(extra,store,verified));
    }
    @Test void finalVerifierDetectsPostWriteScalarAndLobDrift()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(source),store);var written=new OracleUpdateWriter(session,plan).update(row,store,verified);
        var verifier=new TargetVerifier(session,plan);verifier.verify(written);
        fixture.execute("UPDATE "+q("_T")+" SET B=HEXTORAW('FFFF') WHERE ID=90");assertThrows(PlanValidationException.class,()->verifier.verify(written));
        fixture.execute("UPDATE "+q("_T")+" SET B=HEXTORAW('0203'),NOTE='drift' WHERE ID=90");assertThrows(PlanValidationException.class,()->verifier.verify(written));
    }
    @Test void journalsActualOracleImagesAndMappingBeforeReadyWithoutCommitting()throws Exception {
        var binding=RunBinding.from(UUID.randomUUID(),plan);var keys=new ArchiveTestKeys();
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);
            var journal=EncryptedRunJournal.create(directory.resolve("update.odtj"),binding,keys.recipient("recipient"),keys.signing("sender"))) {
            binding.requirePlan(plan);guard.requireHeld(binding);
            journal.appendDurable(new RunEvent.Decisions(plan.decisions().rows()));journal.appendDurable(new RunEvent.State(RunState.DECIDED));
            journal.appendDurable(new RunEvent.State(RunState.APPLYING));
            var candidate=plan.matches().get(source).candidates().getFirst();var before=new CurrentTargetReader(session,plan).lockAndVerify(candidate);
            journal.appendDurable(new RunEvent.BeforeImage(source,candidate.target(),before));
            var store=new KeyMappingStore(plan);var allocated=new KeyAllocator(session,store).allocate(source);journal.appendDurable(new RunEvent.Allocation(allocated));
            var row=new ReferenceRewriter().rewrite(verified.readRow(source),store);var written=new OracleUpdateWriter(session,plan).update(row,store,verified);
            new TargetVerifier(session,plan).verify(written);journal.appendDurable(new RunEvent.RowResult(store.require(source),written.values()));
            guard.requireHeld(binding);journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));assertEquals(RunState.READY_TO_COMMIT,journal.state());
            fixture.connection().rollback();journal.appendDurable(new RunEvent.State(RunState.ROLLED_BACK));assertEquals(RunState.ROLLED_BACK,journal.state());
        }
        try(var query=fixture.connection().prepareStatement("SELECT NOTE,B FROM "+q("_T")+" WHERE ID=90");var result=query.executeQuery()) {
            assertTrue(result.next());assertEquals("before",result.getString(1));assertArrayEquals(new byte[]{0,1},result.getBytes(2));
        }
        assertThrows(java.io.IOException.class,()->LocalRunGuard.acquire(directory.resolve("claims"),binding));
    }
    private KeyMappingStore allocate()throws Exception {var store=new KeyMappingStore(plan);new KeyAllocator(session,store).allocate(source);return store;}
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
    private ColumnRule column(String name,OracleType type,boolean nullable){return new ColumnRule(name,type,nullable,true,false,false);}
}
