package datatransfer.recovery;

import datatransfer.archive.ArchiveTestKeys;
import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.decision.*;
import datatransfer.mapping.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.lang.reflect.*;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer kesinti günlüğünü gerçek Oracle commit, rollback ve sonradan değişen verilerle uzlaştırır.
 * Okuma bağlantısında SELECT dışı SQL yasaktır. Commit yanıt kaybı gerçek commit çağrısından sonra enjekte edilir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class RecoveryIT {
    @TempDir Path directory;
    private OracleTestFixture fixture;private ArchiveTestKeys keys;private SourceRowId source;private TargetRowId target;private RunBinding binding;private RowDecision decision;
    @BeforeEach void prepare()throws Exception {
        fixture=new OracleTestFixture();fixture.createTable("_R","ID NUMBER PRIMARY KEY,NOTE VARCHAR2(40 CHAR),B BLOB");
        fixture.execute("INSERT INTO "+q()+" VALUES(1,'before',HEXTORAW('0001'))");fixture.connection().commit();fixture.awaitFlashbackReady("_R");
        keys=new ArchiveTestKeys();source=new SourceRowId(new SourceDatabaseIdentity("source","source",null),new TableId("SOURCE","ITEMS"),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,"1"))));
        target=new TargetRowId(fixture.table("_R"),source.key());decision=new RowDecision(source,DecisionAction.UPDATE,target,Set.of("NOTE","B"),Set.of());
        var identity=new OracleMetadataReader().identity(new OracleSession(fixture.connection()));var choices=new DecisionSet(1,1,"a".repeat(64),"b".repeat(64),"c".repeat(64),identity,List.of(decision));
        binding=new RunBinding(1,UUID.randomUUID(),UUID.randomUUID(),choices.packageHash(),choices.profileHash(),choices.previewHash(),"d".repeat(64),new DecisionHashes().hash(choices),"e".repeat(64),identity,1,1);
        fixture.connection().rollback();
    }
    @AfterEach void cleanup()throws Exception {if(fixture!=null)fixture.close();}
    @Test void rollbackIsObservedBeforeWithoutChangingUnknownRunState()throws Exception {
        var run=writeRun(false,false);var report=inspect(run);
        assertEquals(ReconciliationReport.Observation.OBSERVED_BEFORE,report.observation());assertEquals(RunState.COMMIT_UNKNOWN,report.runState());assertTrue(report.scn()>0);
    }
    @Test void actualCommitWithLostResponseIsObservedAfterAndNeverRetried()throws Exception {
        var run=writeRun(true,true);var report=inspect(run);
        assertEquals(ReconciliationReport.Observation.OBSERVED_AFTER,report.observation());assertEquals(RunState.COMMIT_UNKNOWN,report.runState());
        assertEquals("after",note());
    }
    @Test void laterModificationIsAmbiguousAndDoesNotRestoreOldData()throws Exception {
        var run=writeRun(true,false);fixture.execute("UPDATE "+q()+" SET NOTE='third state'");fixture.connection().commit();
        var report=inspect(run);assertEquals(ReconciliationReport.Observation.AMBIGUOUS,report.observation());assertEquals("third state",note());
    }
    @Test void lobOnlyDifferenceIsNotMistakenForAnAfterImage()throws Exception {
        var run=writeRun(true,false);fixture.execute("UPDATE "+q()+" SET B=HEXTORAW('FFFF')");fixture.connection().commit();
        assertEquals(ReconciliationReport.Observation.AMBIGUOUS,inspect(run).observation());assertEquals("after",note());
    }
    @Test void incompleteApplyingJournalDoesNotClaimRollback()throws Exception {
        var path=directory.resolve("applying.odtj");try(var journal=create(path)) {decide(journal);journal.appendDurable(new RunEvent.State(RunState.APPLYING));}
        fixture.execute("UPDATE "+q()+" SET NOTE='still pending'");
        var run=new RunRecovery().load(path,keys);var report=inspect(run);
        assertEquals(RunState.APPLYING,report.runState());assertEquals(ReconciliationReport.Observation.AMBIGUOUS,report.observation());
        assertEquals("still pending",note());
        try(var other=new OracleTestFixture();var query=other.connection().prepareStatement("SELECT NOTE FROM "+q());var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("before",rows.getString(1));}
    }
    @Test void wrongTargetIdentityStopsObservationBeforeMatchingRows()throws Exception {
        var t=binding.target();var wrong=new TargetIdentity(t.dbUniqueName(),t.dbName(),t.containerName(),t.serviceName()+"-different",t.sessionUser(),t.currentSchema(),t.databaseMajorVersion(),t.databaseVersion(),t.driverVersion());
        var choices=new DecisionSet(1,binding.decisionRevision(),binding.packageHash(),binding.profileHash(),binding.previewHash(),wrong,List.of(decision));
        binding=new RunBinding(1,binding.runId(),binding.packageId(),binding.packageHash(),binding.profileHash(),binding.previewHash(),binding.metadataHash(),new DecisionHashes().hash(choices),binding.planHash(),wrong,1,1);
        var report=inspect(writeRun(true,false));assertEquals(ReconciliationReport.Observation.AMBIGUOUS,report.observation());assertEquals("TARGET_IDENTITY_CHANGED",report.reason());assertTrue(report.rows().isEmpty());assertEquals("after",note());
    }
    @Test void observationStaysAtOneScnWhenAnotherSessionChangesTheTarget()throws Exception {
        var run=writeRun(false,false);var report=inspect(run,true);
        assertEquals(ReconciliationReport.Observation.OBSERVED_BEFORE,report.observation(),report.toString());assertEquals("third state",note());
    }
    @Test void deletedUpdateTargetIsAmbiguousRatherThanObservedBefore()throws Exception {
        var run=writeRun(false,false);fixture.execute("DELETE FROM "+q());fixture.connection().commit();
        assertEquals(ReconciliationReport.Observation.AMBIGUOUS,inspect(run).observation());
    }
    @Test void indistinguishableBeforeAndAfterImagesDoNotProveACommit()throws Exception {
        var path=directory.resolve("same.odtj");try(var journal=create(path)) {
            decide(journal);journal.appendDurable(new RunEvent.State(RunState.APPLYING));var values=readValues();
            journal.appendDurable(new RunEvent.BeforeImage(source,target,values));journal.appendDurable(new RunEvent.Allocation(new AllocationResult(source,Map.of("ID",values.get("ID")),Set.of())));
            fixture.execute("UPDATE "+q()+" SET NOTE=NOTE");
            journal.appendDurable(new RunEvent.RowResult(new KeyMapping(binding.packageId(),source,target,DecisionAction.UPDATE,MappingState.WRITTEN,Map.of("ID",values.get("ID"))),readValues()));
            journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));fixture.connection().commit();
        }
        var report=inspect(new RunRecovery().load(path,keys));assertEquals(ReconciliationReport.Observation.AMBIGUOUS,report.observation());assertEquals("NO_DISTINGUISHING_CHANGE",report.reason());
    }
    @Test void missingSelectedColumnIsUnconfirmedRatherThanSilentlyIgnored()throws Exception {
        var run=writeRun(true,false);fixture.execute("ALTER TABLE "+q()+" DROP COLUMN B");
        assertEquals(ReconciliationReport.Observation.AMBIGUOUS,inspect(run).observation());
    }
    private RecoverableRun writeRun(boolean commit,boolean loseResponse)throws Exception {
        var path=directory.resolve("run.odtj");try(var journal=create(path)) {
            decide(journal);journal.appendDurable(new RunEvent.State(RunState.APPLYING));journal.appendDurable(new RunEvent.BeforeImage(source,target,readValues()));
            journal.appendDurable(new RunEvent.Allocation(new AllocationResult(source,Map.of("ID",new EncodedValue(OracleType.NUMBER,"1",null)),Set.of())));
            fixture.execute("UPDATE "+q()+" SET NOTE='after',B=HEXTORAW('1234')");
            journal.appendDurable(new RunEvent.RowResult(new KeyMapping(binding.packageId(),source,target,DecisionAction.UPDATE,MappingState.WRITTEN,Map.of("ID",new EncodedValue(OracleType.NUMBER,"1",null))),readValues()));
            journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));
            if(commit) {
                if(loseResponse) {
                    var calls=new int[1];var connection=(Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Connection.class},(p,m,a)->{
                        if(m.getName().equals("commit")){calls[0]++;fixture.connection().commit();throw new SQLException("Injected commit response loss",null,17002);}
                        try{return m.invoke(fixture.connection(),a);}catch(InvocationTargetException error){throw error.getCause();}
                    });
                    assertThrows(SQLException.class,connection::commit);assertEquals(1,calls[0]);journal.appendDurable(new RunEvent.State(RunState.COMMIT_UNKNOWN));
                }else fixture.connection().commit();
            }else fixture.connection().rollback();
        }
        return new RunRecovery().load(path,keys);
    }
    private ReconciliationReport inspect(RecoverableRun run)throws Exception {return inspect(run,false);}
    private ReconciliationReport inspect(RecoverableRun run,boolean mutateAfterScn)throws Exception {
        try(var reader=new OracleTestFixture()) {
            var changed=new boolean[1];
            var connection=(Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Connection.class},(p,m,a)->{
                if(Set.of("commit","rollback","createStatement","prepareCall","setAutoCommit").contains(m.getName()))throw new AssertionError("Reconciliation changed its session");
                if(m.getName().equals("prepareStatement")&&!((String)a[0]).stripLeading().toUpperCase(Locale.ROOT).startsWith("SELECT "))throw new AssertionError("Reconciliation issued non-SELECT SQL");
                if(mutateAfterScn&&!changed[0]&&m.getName().equals("prepareStatement")&&((String)a[0]).contains(" AS OF SCN ")) {
                    changed[0]=true;fixture.execute("UPDATE "+q()+" SET NOTE='third state'");fixture.connection().commit();
                }
                try{return m.invoke(reader.connection(),a);}catch(InvocationTargetException error){throw error.getCause();}
            });
            return new Reconciler().inspect(new OracleSession(connection),run);
        }
    }
    private Map<String,EncodedValue> readValues()throws Exception {
        var columns=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table("_R")).orElseThrow().columns();
        try(var query=fixture.connection().prepareStatement("SELECT ID,NOTE,B FROM "+q());var rows=query.executeQuery()) {
            assertTrue(rows.next());var codec=new OracleValueCodec();var result=new LinkedHashMap<String,EncodedValue>();int position=1;
            for(String name:List.of("ID","NOTE","B"))result.put(name,codec.encode(rows,position++,columns.get(name),type->new HashOnlyLob(),TransferLimits.defaults().maxLobBytes()));return result;
        }
    }
    private EncryptedRunJournal create(Path path)throws Exception{return EncryptedRunJournal.create(path,binding,keys.recipient("recipient"),keys.signing("sender"));}
    private void decide(RunJournal journal)throws Exception {journal.appendDurable(new RunEvent.Decisions(List.of(decision)));journal.appendDurable(new RunEvent.State(RunState.DECIDED));}
    private String q(){return fixture.qualified(fixture.table("_R"));}
    private String note()throws Exception {try(var query=fixture.connection().prepareStatement("SELECT NOTE FROM "+q());var rows=query.executeQuery()){assertTrue(rows.next());return rows.getString(1);}}
    /**
     * Gerçek LOB içeriğini diske çıkarmadan test günlüğünün içerik özetine aktarır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class HashOnlyLob implements LobWrite {
        @Override public java.io.OutputStream output(){return java.io.OutputStream.nullOutputStream();}
        @Override public String finish(){return "fixture-fingerprint";}
        @Override public void close(){}
    }
}
