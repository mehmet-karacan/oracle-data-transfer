package datatransfer.sqlclient;

import datatransfer.archive.*;
import datatransfer.codec.OracleTextRules;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.execution.*;
import datatransfer.mapping.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.recovery.*;
import datatransfer.selection.SelectionPlanner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer gözetimli SQL yürütücüsünü gerçek istemci, Oracle ve şifreli günlükle sınar.
 * Her test ayrı fixture hedefinde çalışır. Kalıcı eşleme ve READY olayı öncesinde commit yapılmamalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class SqlClientIT {
    private final SqlClientTrace trace=new SqlClientTrace();
    @TempDir Path directory;
    private OracleTestFixture fixture;
    private VerifiedPackage source;
    private ExecutionPlan plan;
    private ScriptArtifact artifact;
    private ArchiveTestKeys keys;
    @AfterEach void cleanup()throws Exception {try{if(source!=null)source.close();}finally{if(fixture!=null)fixture.close();}}

    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void commitsOnlyAfterFixedMappingsAndReadyAreDurable(ClientExecutable.Kind kind)throws Exception {
        prepare();var binding=RunBinding.from(UUID.randomUUID(),plan);var path=directory.resolve("run.odtj");
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(path,binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var observed=new ObservedJournal(journal,null);var result=runner().run(SqlClientTestSupport.client(kind),artifact,observed,guard);
            assertEquals(ApplyOutcome.COMMITTED,result.outcome(),result.failureCode()+trace.summary());assertTrue(result.journalRecorded());assertTrue(observed.ready);
            assertEquals(2,observed.fixed);assertEquals(2,observed.results);assertEquals(RunState.COMMITTED,journal.state());
        }
        try(var query=fixture.connection().prepareStatement("SELECT ID,CODE,NOTE,AUDIT_VALUE FROM "+q("_T")+" ORDER BY ID");var rows=query.executeQuery()) {
            assertTrue(rows.next());assertEquals(90,rows.getInt(1));assertEquals("existing",rows.getString(2));assertEquals("incoming",rows.getString(3));assertEquals(7,rows.getInt(4));
            assertTrue(rows.next());assertEquals(100,rows.getInt(1));assertEquals("new",rows.getString(2));assertEquals("inserted",rows.getString(3));assertEquals(7,rows.getInt(4));assertFalse(rows.next());
        }
        var recovered=new RunRecovery().load(path,keys);assertEquals(RunState.COMMITTED,recovered.state());assertEquals(2,recovered.fixedMappings().size());assertEquals(2,recovered.mappings().size());
        var replay=RunBinding.from(UUID.randomUUID(),plan);assertThrows(IOException.class,()->LocalRunGuard.acquire(directory.resolve("claims"),replay));
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void journalReadyFailureRollsBackBothInsertAndUpdate(ClientExecutable.Kind kind)throws Exception {
        prepare();var binding=RunBinding.from(UUID.randomUUID(),plan);
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(directory.resolve("failed.odtj"),binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var observed=new ObservedJournal(journal,RunState.READY_TO_COMMIT);var result=runner().run(SqlClientTestSupport.client(kind),artifact,observed,guard);
            assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome(),result.failureCode());assertTrue(result.journalRecorded());assertEquals(2,observed.results);assertEquals(RunState.ROLLED_BACK,journal.state());
        }
        assertBefore();
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void changedTargetMetadataBlocksNativeApplication(ClientExecutable.Kind kind)throws Exception {
        prepare();fixture.execute("ALTER TABLE "+q("_T")+" ADD EXTRA NUMBER");var binding=RunBinding.from(UUID.randomUUID(),plan);
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(directory.resolve("schema.odtj"),binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var result=runner().run(SqlClientTestSupport.client(kind),artifact,journal,guard);assertEquals(ApplyOutcome.NOT_STARTED,result.outcome());
        }
        assertBefore();
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void changedAllocatedKeyIsRejectedBeforeAnyRowIsWritten(ClientExecutable.Kind kind)throws Exception {
        prepare();fixture.execute("INSERT INTO "+q("_T")+"(ID,CODE,NOTE) VALUES(100,'other','concurrent')");fixture.connection().commit();var binding=RunBinding.from(UUID.randomUUID(),plan);var path=directory.resolve("collision.odtj");
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(path,binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var result=runner().run(SqlClientTestSupport.client(kind),artifact,journal,guard);assertNotEquals(ApplyOutcome.COMMITTED,result.outcome());
        }
        var recovered=new RunRecovery().load(path,keys);assertTrue(recovered.mappings().isEmpty());
        try(var query=fixture.connection().prepareStatement("SELECT NOTE FROM "+q("_T")+" WHERE ID=90");var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("before",rows.getString(1));}
    }
    @ParameterizedTest @MethodSource("faults")
    void nativeFailuresNeverCommitOrAutomaticallyRetry(ClientExecutable.Kind kind,String fault)throws Exception {
        prepare();var binding=RunBinding.from(UUID.randomUUID(),plan);var path=directory.resolve("fault.odtj");var connection=new java.util.concurrent.atomic.AtomicReference<FaultConnection>();
        var profile=SqlClientTestSupport.profile();CredentialProvider credentials=reference->SqlClientTestSupport.password();
        var runner=new SqlClientRunner(profile,credentials,directory,Duration.ofSeconds(30),trace.factory(client->{
            var opened=new FaultConnection(SqlClientChannel.open(client,profile,credentials,directory,Duration.ofSeconds(30)),fault,q("_T"));connection.set(opened);return opened;
        }));
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(path,binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var result=runner.run(SqlClientTestSupport.client(kind),artifact,journal,guard);
            assertEquals(fault.equals("commit_reply")?ApplyOutcome.COMMIT_UNKNOWN:fault.equals("late_change")?ApplyOutcome.ROLLED_BACK:ApplyOutcome.ROLLBACK_UNKNOWN,result.outcome(),result.failureCode()+trace.summary());
        }
        var actual=connection.get();assertNotNull(actual);var recovered=new RunRecovery().load(path,keys);
        if(fault.equals("commit_reply")) {
            assertEquals(1,actual.commits);assertEquals(0,actual.rollbacks);assertEquals(RunState.COMMIT_UNKNOWN,recovered.state());
            try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_T")+" WHERE NOTE IN ('incoming','inserted')");var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(2,rows.getInt(1));}
            assertEquals(ReconciliationReport.Observation.OBSERVED_AFTER,new Reconciler().inspect(new OracleSession(fixture.connection()),recovered).observation());
        }else {assertEquals(0,actual.commits);assertEquals(fault.equals("late_change")?RunState.ROLLED_BACK:RunState.APPLYING,recovered.state());assertEquals(fault.equals("late_change")?2:1,recovered.mappings().size());assertBefore();}
        assertThrows(IOException.class,()->LocalRunGuard.acquire(directory.resolve("claims"),RunBinding.from(UUID.randomUUID(),plan)));
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void committedDataRemainsKnownWhenTerminalJournalFails(ClientExecutable.Kind kind)throws Exception {
        prepare();var binding=RunBinding.from(UUID.randomUUID(),plan);var path=directory.resolve("terminal.odtj");
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(path,binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var result=runner().run(SqlClientTestSupport.client(kind),artifact,new ObservedJournal(journal,RunState.COMMITTED),guard);
            assertEquals(ApplyOutcome.COMMITTED,result.outcome());assertFalse(result.journalRecorded());assertEquals(RunState.READY_TO_COMMIT,journal.state());
        }
        assertEquals(RunState.COMMIT_UNKNOWN,new RunRecovery().load(path,keys).state());
        try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_T")+" WHERE NOTE IN ('incoming','inserted')");var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(2,rows.getInt(1));}
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void changedPreimageRollsBackWithoutWritingAnyRow(ClientExecutable.Kind kind)throws Exception {
        prepare();fixture.execute("UPDATE "+q("_T")+" SET NOTE='concurrent' WHERE ID=90");fixture.connection().commit();var binding=RunBinding.from(UUID.randomUUID(),plan);var path=directory.resolve("preimage.odtj");
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(path,binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var result=runner().run(SqlClientTestSupport.client(kind),artifact,journal,guard);assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());
        }
        assertTrue(new RunRecovery().load(path,keys).mappings().isEmpty());
        try(var query=fixture.connection().prepareStatement("SELECT ID,NOTE FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(90,rows.getInt(1));assertEquals("concurrent",rows.getString(2));assertFalse(rows.next());}
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void fixedMappingStorageFailurePreventsAllDml(ClientExecutable.Kind kind)throws Exception {
        prepare();var binding=RunBinding.from(UUID.randomUUID(),plan);var path=directory.resolve("mapping-failure.odtj");
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(path,binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var observed=new ObservedJournal(journal,null);observed.closeBeforeFixed=true;
            var result=runner().run(SqlClientTestSupport.client(kind),artifact,observed,guard);assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());assertFalse(result.journalRecorded());assertEquals(0,observed.results);
        }
        var recovered=new RunRecovery().load(path,keys);assertTrue(recovered.fixedMappings().isEmpty());assertTrue(recovered.mappings().isEmpty());assertBefore();
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void knownCommitSurvivesClientCleanupFailure(ClientExecutable.Kind kind)throws Exception {
        prepare();var binding=RunBinding.from(UUID.randomUUID(),plan);var profile=SqlClientTestSupport.profile();CredentialProvider credentials=reference->SqlClientTestSupport.password();
        var runner=new SqlClientRunner(profile,credentials,directory,Duration.ofSeconds(30),client->new FaultConnection(SqlClientChannel.open(client,profile,credentials,directory,Duration.ofSeconds(30)),"close_failure",q("_T")));
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(directory.resolve("close.odtj"),binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var result=runner.run(SqlClientTestSupport.client(kind),artifact,journal,guard);assertEquals(ApplyOutcome.COMMITTED,result.outcome());assertTrue(result.journalRecorded());
        }
        try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_T")+" WHERE NOTE IN ('incoming','inserted')");var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(2,rows.getInt(1));}
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void rejectsNativeSchemaEvenWhenJdbcMetadataMatches(ClientExecutable.Kind kind)throws Exception {
        prepare();var binding=RunBinding.from(UUID.randomUUID(),plan);var profile=SqlClientTestSupport.profile();CredentialProvider credentials=reference->SqlClientTestSupport.password();
        var runner=new SqlClientRunner(profile,credentials,directory,Duration.ofSeconds(30),client->{
            var channel=SqlClientChannel.open(client,profile,credentials,directory,Duration.ofSeconds(30));
            try {String marker="ODT_"+UUID.randomUUID().toString().replace("-","");channel.exchange("ALTER SESSION SET CURRENT_SCHEMA=SYS;\nSELECT '"+marker+"' FROM DUAL;\n",marker);return channel;}
            catch(IOException|RuntimeException failure){channel.close();throw failure;}
        });
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(directory.resolve("native-scope.odtj"),binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var result=runner.run(SqlClientTestSupport.client(kind),artifact,journal,guard);assertNotEquals(ApplyOutcome.COMMITTED,result.outcome());assertEquals(RunState.DECIDED,journal.state());
        }
        assertBefore();
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void commitsActualUpdateAuditWithFixedKeyJournal(ClientExecutable.Kind kind)throws Exception {
        prepare(true);var binding=RunBinding.from(UUID.randomUUID(),plan);var path=directory.resolve("audit.odtj");
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(path,binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var result=runner().run(SqlClientTestSupport.client(kind),artifact,journal,guard);assertEquals(ApplyOutcome.COMMITTED,result.outcome(),result.failureCode());
        }
        try(var query=fixture.connection().prepareStatement("SELECT ID,AUDIT_VALUE FROM "+q("_T")+" ORDER BY ID");var rows=query.executeQuery()) {
            assertTrue(rows.next());assertEquals(90,rows.getInt(1));assertEquals(8,rows.getInt(2));assertTrue(rows.next());assertEquals(100,rows.getInt(1));assertEquals(7,rows.getInt(2));assertFalse(rows.next());
        }
        var recovered=new RunRecovery().load(path,keys);assertEquals(2,recovered.fixedMappings().size());assertEquals(2,recovered.mappings().size());
        assertEquals(ReconciliationReport.Observation.OBSERVED_AFTER,new Reconciler().inspect(new OracleSession(fixture.connection()),recovered).observation());
    }
    private static java.util.stream.Stream<Arguments> faults(){return Arrays.stream(ClientExecutable.Kind.values()).flatMap(kind->java.util.stream.Stream.of("sql","sp2","marker","commit_reply","late_change").map(fault->Arguments.of(kind,fault)));}
    private SqlClientRunner runner()throws Exception {
        var profile=SqlClientTestSupport.profile();CredentialProvider credentials=reference->SqlClientTestSupport.password();
        return new SqlClientRunner(profile,credentials,directory,Duration.ofSeconds(30),trace.factory(client->SqlClientChannel.open(client,profile,credentials,directory,Duration.ofSeconds(30))));
    }
    private void prepare()throws Exception {prepare(false);}
    private void prepare(boolean updateAudit)throws Exception {
        fixture=new OracleTestFixture();fixture.createSequence("_SQ");String fields="ID NUMBER PRIMARY KEY,CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(30 CHAR),AUDIT_VALUE NUMBER DEFAULT 7 NOT NULL";
        fixture.createTable("_S",fields);fixture.createTableWithImmediateSegments("_T",fields);
        if(updateAudit)fixture.createTrigger("_TR","BEFORE UPDATE ON "+q("_T")+" FOR EACH ROW BEGIN :NEW.AUDIT_VALUE := :OLD.AUDIT_VALUE + 1; END;");
        fixture.execute("INSERT INTO "+q("_S")+" VALUES(1,'existing','incoming',99)");fixture.execute("INSERT INTO "+q("_S")+" VALUES(2,'new','inserted',99)");fixture.execute("INSERT INTO "+q("_T")+"(ID,CODE,NOTE) VALUES(90,'existing','before')");fixture.connection().commit();fixture.awaitFlashbackReady("_S");fixture.awaitFlashbackReady("_T");
        var columns=List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,false),new ColumnRule("CODE",OracleType.VARCHAR2,false,true,false,true),new ColumnRule("NOTE",OracleType.VARCHAR2,true,true,false,false),new ColumnRule("AUDIT_VALUE",OracleType.NUMBER,false,true,false,false,null,true,updateAudit));
        var table=new TableProfile(fixture.table("_S"),fixture.table("_T"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),columns,List.of("CODE"),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_SQ")));
        var profile=new Profile(1,"native-runner",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())),List.of(),TransferLimits.defaults());
        var session=new OracleSession(fixture.connection());keys=new ArchiveTestKeys();var path=directory.resolve("source.odtp");
        try(var selected=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selected,keys.recipient("recipient"),keys.signing("sender"),path);}
        source=new PackageVerifier().verify(path,keys);var metadata=new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET);var approvals=new HashSet<String>();metadata.tables().values().forEach(t->t.triggers().forEach(trigger->approvals.add(trigger.bodyHash())));
        var preview=new ConflictScanner().preview(session,source,profile,metadata,approvals);
        var choices=preview.rows().entrySet().stream().map(e->e.getValue().match().status()==MatchResolution.Status.VERIFIED?new RowDecision(e.getKey(),DecisionAction.UPDATE,e.getValue().match().candidates().getFirst().target(),Set.of("NOTE"),Set.of()):new RowDecision(e.getKey(),DecisionAction.INSERT_NEW,null,Set.of(),Set.of())).toList();
        plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,choices),profile,source);var mappings=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,mappings);for(var id:plan.rows().keySet())allocator.allocate(id);
        artifact=new SqlScriptRenderer(OracleTextRules.read(fixture.connection())).render(plan,mappings,source);
    }
    private void assertBefore()throws Exception {try(var query=fixture.connection().prepareStatement("SELECT ID,NOTE FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(90,rows.getInt(1));assertEquals("before",rows.getString(2));assertFalse(rows.next());}}
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
    /**
     * Gerçek günlük yazımlarını izler ve hedefte commit edilmemiş görüntünün dışarıdan görünmediğini denetler.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private final class ObservedJournal implements RunJournal {
        private final RunJournal delegate;private final RunState fail;
        private int fixed,results;private boolean ready,closeBeforeFixed;
        ObservedJournal(RunJournal delegate,RunState fail){this.delegate=delegate;this.fail=fail;}
        public RunBinding binding(){return delegate.binding();}public RunState state(){return delegate.state();}public void close(){}
        public void appendDurable(RunEvent event)throws IOException {
            if(event instanceof RunEvent.FixedMapping){assertEquals(0,results);checkBefore();if(closeBeforeFixed)delegate.close();}
            if(event instanceof RunEvent.RowResult){assertEquals(2,fixed);results++;}
            if(event instanceof RunEvent.State value&&value.state()==RunState.READY_TO_COMMIT){assertEquals(2,results);checkBefore();if(fail==value.state())throw new IOException("injected durable failure");}
            if(event instanceof RunEvent.State value&&value.state()==fail)throw new IOException("injected terminal failure");
            delegate.appendDurable(event);
            if(event instanceof RunEvent.FixedMapping)fixed++;
            if(event instanceof RunEvent.State value&&value.state()==RunState.READY_TO_COMMIT)ready=true;
        }
        private void checkBefore()throws IOException {try{assertBefore();}catch(java.sql.SQLException failure){throw new IOException("Test observation failed.");}catch(Exception failure){throw new IOException("Test observation failed.");}}
    }
    /**
     * Gerçek istemcinin ikinci yazımına hata ekler veya gerçek commit yanıtını uygulama sınırında kaybettirir.
     * Fiziksel ağ kesintisi taklidi değildir. Veritabanı işlemleri gerçek kanaldan geçer.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class FaultConnection implements SqlClientConnection {
        private final SqlClientConnection delegate;private final String fault,table;private int writes,commits,rollbacks;
        FaultConnection(SqlClientConnection delegate,String fault,String table){this.delegate=delegate;this.fault=fault;this.table=table;}
        public void exchange(String sql,String marker)throws IOException {
            boolean commit=sql.startsWith("COMMIT;");if(commit)commits++;if(sql.startsWith("ROLLBACK;"))rollbacks++;
            delegate.exchange(sql,marker);if(commit&&fault.equals("commit_reply"))throw new IOException("injected lost commit response");
        }
        public void read(String sql,String marker,SqlRowImage image)throws IOException {
            if((sql.contains("\nINSERT INTO ")||sql.contains("\nUPDATE "))&&++writes==2) {
                if(fault.equals("sql"))delegate.exchange("BEGIN RAISE_APPLICATION_ERROR(-20989,'ODT_TEST'); END;\n/\nSELECT '"+marker+"' FROM DUAL;\n",marker);
                if(fault.equals("sp2"))delegate.exchange("ODT_INVALID_COMMAND\nSELECT '"+marker+"' FROM DUAL;\n",marker);
                if(fault.equals("marker")){delegate.read(sql.replace(marker,marker+"_MISSING")+"EXIT FAILURE ROLLBACK\n",marker,image);throw new AssertionError("Missing marker was accepted.");}
            }
            delegate.read(sql,marker,image);
            if(writes==2&&fault.equals("late_change")){String changed="ODT_"+UUID.randomUUID().toString().replace("-","");delegate.exchange("UPDATE "+table+" SET NOTE='late' WHERE ID=90;\nSELECT '"+changed+"' FROM DUAL;\n",changed);}
        }
        public void close(){delegate.close();if(fault.equals("close_failure"))throw new IllegalStateException("injected cleanup failure");}
    }
}
