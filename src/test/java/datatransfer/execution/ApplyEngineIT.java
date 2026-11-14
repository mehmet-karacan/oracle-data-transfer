package datatransfer.execution;

import datatransfer.archive.*;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.recovery.*;
import datatransfer.selection.SelectionPlanner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.lang.reflect.*;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer bütün uygulama akışını gerçek parent, child, UPDATE ve LOB kayıtlarıyla sınar.
 * JDBC sınırında enjekte edilen hatalarda gerçek commit veya rollback sonucunu ayrı Oracle bağlantısından okur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ApplyEngineIT {
    @TempDir static Path directory;
    private OracleTestFixture fixture;
    private VerifiedPackage verified;
    private Profile profile;
    private ArchiveTestKeys recoveryKeys;
    private ExecutionPlan plan;
    @BeforeAll void setup()throws Exception {
        fixture=new OracleTestFixture();recoveryKeys=new ArchiveTestKeys();
        String parent="ID NUMBER PRIMARY KEY,CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(40 CHAR)";
        String update=parent+",B BLOB";
        fixture.createTable("_SP",parent);fixture.createTable("_TP",parent);
        fixture.createTable("_SC",parent+",P_ID NUMBER NOT NULL,B BLOB,FOREIGN KEY(P_ID) REFERENCES "+q("_SP")+"(ID)");
        fixture.createTable("_TC",parent+",P_ID NUMBER NOT NULL,B BLOB,FOREIGN KEY(P_ID) REFERENCES "+q("_TP")+"(ID)");
        fixture.createTable("_SU",update);fixture.createTable("_TU",update);fixture.createSequence("_PSQ");fixture.createSequence("_CSQ");
        fixture.execute("INSERT INTO "+q("_SP")+" VALUES(1,'P1','source P1')");fixture.execute("INSERT INTO "+q("_SP")+" VALUES(2,'P2','new parent')");
        fixture.execute("INSERT INTO "+q("_SC")+" VALUES(10,'C10','new child',2,HEXTORAW('AAFF'))");
        fixture.execute("INSERT INTO "+q("_SU")+" VALUES(3,'U3','new update',HEXTORAW('1234'))");fixture.connection().commit();
        for(String suffix:List.of("_SP","_TP","_SC","_TC","_SU","_TU"))fixture.awaitFlashbackReady(suffix);
        var tables=List.of(definition("_SP","_TP","_PSQ"),definition("_SC","_TC","_CSQ"),definition("_SU","_TU",null));
        profile=new Profile(1,"apply-test",tables,tables.stream().map(t->new RootSelection(t.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())).toList(),List.of(),TransferLimits.defaults());
        var packageKeys=new ArchiveTestKeys();var path=directory.resolve("apply.odtp");var session=new OracleSession(fixture.connection());
        try(var selected=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selected,packageKeys.recipient("recipient"),packageKeys.signing("sender"),path);}
        verified=new PackageVerifier().verify(path,packageKeys);
    }
    @BeforeEach void reset()throws Exception {
        fixture.connection().rollback();fixture.execute("DELETE FROM "+q("_TC"));fixture.execute("DELETE FROM "+q("_TP"));fixture.execute("DELETE FROM "+q("_TU"));
        fixture.execute("INSERT INTO "+q("_TP")+" VALUES(90,'P1','keep parent')");fixture.execute("INSERT INTO "+q("_TC")+" VALUES(900,'OLD','keep child',90,HEXTORAW('00'))");
        fixture.execute("INSERT INTO "+q("_TU")+" VALUES(93,'U3','before update',HEXTORAW('0001'))");fixture.connection().commit();
        preparePlan(false);
    }
    private void preparePlan(boolean updateChild)throws Exception {
        var session=new OracleSession(fixture.connection());var preview=new ConflictScanner().preview(session,verified,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));
        var choices=new ArrayList<RowDecision>();
        for(var entry:preview.rows().entrySet()) {
            var id=entry.getKey();var match=entry.getValue().match();
            if(id.table().equals(fixture.table("_SU")))choices.add(new RowDecision(id,DecisionAction.UPDATE,match.candidates().getFirst().target(),Set.of("NOTE","B"),Set.of()));
            else if(updateChild&&id.table().equals(fixture.table("_SC")))choices.add(new RowDecision(id,DecisionAction.UPDATE,match.candidates().getFirst().target(),Set.of("NOTE","B","P_ID"),Set.of()));
            else if(match.status()==MatchResolution.Status.VERIFIED)choices.add(new RowDecision(id,DecisionAction.SKIP_REUSE,match.candidates().getFirst().target(),Set.of(),Set.of()));
            else choices.add(new RowDecision(id,DecisionAction.INSERT_NEW,null,Set.of(),Set.of()));
        }
        plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,choices),profile,verified);fixture.connection().rollback();
    }
    @AfterAll void cleanup()throws Exception {try{if(verified!=null)verified.close();}finally{if(fixture!=null)fixture.close();}}
    @Test void commitsMixedPlanOnceAndPreservesExistingChildren()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.COMMITTED,result.outcome());assertTrue(result.journalRecorded());assertEquals(RunState.COMMITTED,run.journal.state());
            assertEquals(1,monitor.commits);assertEquals(0,monitor.rollbacks);assertTrue(monitor.sql.getFirst().startsWith("SET TRANSACTION ISOLATION LEVEL SERIALIZABLE"));
            assertTrue(monitor.sql.stream().noneMatch(s->s.matches("(?is)\\s*(CREATE|ALTER|DROP|TRUNCATE|GRANT).*")));assertAfter();
        }
    }
    @Test void journalFailureBeforeCommitRollsBackEveryBusinessChange()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());var journal=new FaultJournal(run.journal);
            var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,journal,run.guard);
            assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());assertEquals(0,monitor.commits);assertEquals(1,monitor.rollbacks);assertBefore();
            try(var query=target.connection().prepareStatement("SELECT "+q("_PSQ")+".CURRVAL FROM DUAL");var rows=query.executeQuery()){assertTrue(rows.next());assertTrue(rows.getLong(1)>=100);}
        }
    }
    @Test void stalePreviewStopsBeforeBusinessDml()throws Exception {
        fixture.execute("UPDATE "+q("_TU")+" SET NOTE='concurrent' WHERE ID=93");fixture.connection().commit();
        try(var target=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());assertEquals(0,monitor.commits);assertTrue(monitor.sql.stream().noneMatch(s->s.startsWith("INSERT ")||s.startsWith("UPDATE ")));
            assertEquals("concurrent",scalar("SELECT NOTE FROM "+q("_TU")+" WHERE ID=93"));assertEquals("1",scalar("SELECT COUNT(*) FROM "+q("_TP")));
        }
    }
    @Test void unexpectedAffectedRowsRollsBackTheActuallyExecutedInsert()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());monitor.wrongAffectedRows=true;
            var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());assertTrue(monitor.insertExecuted);assertEquals(0,monitor.commits);assertBefore();
        }
    }
    @Test void lostCommitResponseIsUnknownAndNeverRetriedOrRolledBackByEngine()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());monitor.loseCommitResponse=true;
            var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.COMMIT_UNKNOWN,result.outcome());assertEquals(RunState.COMMIT_UNKNOWN,run.journal.state());assertEquals(1,monitor.commits);assertEquals(0,monitor.rollbacks);assertAfter();
        }
    }
    @Test void refusesAnAlreadyActiveTransactionWithoutRollingBackCallerWork()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            try(var statement=target.connection().prepareStatement("UPDATE "+q("_TU")+" SET NOTE='caller pending' WHERE ID=93")){statement.executeUpdate();}
            var monitor=new Monitor(target.connection());var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.NOT_STARTED,result.outcome());assertEquals(0,monitor.commits);assertEquals(0,monitor.rollbacks);
            try(var query=target.connection().prepareStatement("SELECT NOTE FROM "+q("_TU")+" WHERE ID=93");var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("caller pending",rows.getString(1));}
            target.connection().rollback();assertBefore();
        }
    }
    @Test void concurrentUniqueWinnerSurvivesWhileOurWholeTransactionRollsBack()throws Exception {
        try(var target=new OracleTestFixture();var competitor=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());monitor.beforeInsert=()->{
                try(var statement=competitor.connection().prepareStatement("INSERT INTO "+q("_TP")+" VALUES(9999,'P2','race winner')")){statement.executeUpdate();}competitor.connection().commit();
            };monitor.insertTarget=q("_TP");
            var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());assertEquals(0,monitor.commits);assertEquals(1,monitor.rollbacks);
            assertTrue(Set.of("ORACLE_1","ORACLE_8177").contains(result.failureCode()),result.failureCode());
            assertEquals("9999",scalar("SELECT ID FROM "+q("_TP")+" WHERE CODE='P2'"));assertEquals("1",scalar("SELECT COUNT(*) FROM "+q("_TC")));assertEquals("before update",scalar("SELECT NOTE FROM "+q("_TU")+" WHERE ID=93"));
        }
    }
    @Test void concurrentChangeAfterTransactionStartIsNotReadAsAnApprovedPreimage()throws Exception {
        try(var target=new OracleTestFixture();var competitor=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());monitor.beforeLock=()->{
                try(var statement=competitor.connection().prepareStatement("UPDATE "+q("_TU")+" SET NOTE='changed after snapshot' WHERE ID=93")){statement.executeUpdate();}competitor.connection().commit();
            };monitor.lockTarget=q("_TU");
            var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());assertEquals(0,monitor.commits);
            assertTrue(Set.of("ORACLE_8177","STALE_TARGET_PREIMAGE").contains(result.failureCode()),result.failureCode());
            assertEquals("changed after snapshot",scalar("SELECT NOTE FROM "+q("_TU")+" WHERE ID=93"));assertEquals("1",scalar("SELECT COUNT(*) FROM "+q("_TP")));
        }
    }
    @Test void confirmedCommitIsReportedEvenIfItsTerminalJournalWriteFails()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,new FaultJournal(run.journal,RunState.COMMITTED),run.guard);
            assertEquals(ApplyOutcome.COMMITTED,result.outcome());assertFalse(result.journalRecorded());assertEquals("JOURNAL_TERMINAL_FAILED",result.failureCode());
            assertEquals(RunState.READY_TO_COMMIT,run.journal.state());assertEquals(1,monitor.commits);assertEquals(0,monitor.rollbacks);assertAfter();
        }
    }
    @Test void rollbackResponseLossRemainsUnconfirmed()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());monitor.wrongAffectedRows=true;monitor.loseRollbackResponse=true;
            var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.ROLLBACK_UNKNOWN,result.outcome());assertFalse(result.journalRecorded());assertEquals(RunState.APPLYING,run.journal.state());
            assertEquals(0,monitor.commits);assertEquals(1,monitor.rollbacks);assertBefore();
        }
    }
    @Test void failureClosingSuccessfulBeginStatementRollsBackOwnedTransaction()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());monitor.failBeginClose=true;
            var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());assertEquals(1,monitor.rollbacks);assertEquals(0,monitor.commits);assertBefore();
        }
    }
    @Test void finalWholePlanCheckDetectsLaterChangesToAnAlreadyVerifiedRow()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());var journal=new SideEffectJournal(run.journal,()->{
                try(var statement=target.connection().prepareStatement("UPDATE "+q("_TP")+" SET NOTE='later change' WHERE ID=90")){statement.executeUpdate();}
            });
            var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,journal,run.guard);
            assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());assertEquals(0,monitor.commits);assertBefore();assertEquals("keep parent",scalar("SELECT NOTE FROM "+q("_TP")+" WHERE ID=90"));
        }
    }
    @Test void closedLocalGuardStopsBeforeAnyTargetSql()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            run.guard.close();var monitor=new Monitor(target.connection());
            var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.NOT_STARTED,result.outcome());assertTrue(monitor.sql.isEmpty());assertEquals(0,monitor.commits);assertEquals(0,monitor.rollbacks);assertBefore();
        }
    }
    @Test void autocommitSessionIsRejectedWithoutChangingItsConfiguration()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            target.connection().setAutoCommit(true);
            try {
                var monitor=new Monitor(target.connection());var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
                assertEquals(ApplyOutcome.NOT_STARTED,result.outcome());assertTrue(monitor.sql.isEmpty());assertTrue(target.connection().getAutoCommit());assertEquals(0,monitor.commits);assertEquals(0,monitor.rollbacks);assertBefore();
            }finally {target.connection().setAutoCommit(false);}
        }
    }
    @Test void selectedChildUpdateUsesTheNewParentsActualIdAndKeepsItsOwnId()throws Exception {
        fixture.execute("UPDATE "+q("_TC")+" SET CODE='C10' WHERE ID=900");fixture.connection().commit();preparePlan(true);
        try(var target=new OracleTestFixture();var run=run()) {
            var result=new ApplyEngine().apply(new OracleSession(target.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.COMMITTED,result.outcome(),result.failureCode());
            assertEquals("1",scalar("SELECT COUNT(*) FROM "+q("_TC")+" C JOIN "+q("_TP")+" P ON C.P_ID=P.ID WHERE C.ID=900 AND C.CODE='C10' AND P.CODE='P2' AND P.ID<>2"));
            assertEquals("new child",scalar("SELECT NOTE FROM "+q("_TC")+" WHERE ID=900"));assertEquals("1",scalar("SELECT COUNT(*) FROM "+q("_TC")));
            assertEquals("keep parent",scalar("SELECT NOTE FROM "+q("_TP")+" WHERE ID=90"));
        }
    }
    @Test void unexpectedUpdateCountRollsBackTheActualUpdate()throws Exception {
        try(var target=new OracleTestFixture();var run=run()) {
            var monitor=new Monitor(target.connection());monitor.wrongUpdateCount=true;
            var result=new ApplyEngine().apply(new OracleSession(monitor.connection()),plan,verified,run.journal,run.guard);
            assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());assertTrue(monitor.updateExecuted);assertEquals(0,monitor.commits);assertBefore();
        }
    }
    @Test void recoversMixedCommitWithoutTerminalRecordAndBlocksTheSameClaim()throws Exception {
        Path path;
        try(var target=new OracleTestFixture();var run=run()) {
            path=directory.resolve(run.journal.binding().runId().toString()).resolve("run.odtj");
            var result=new ApplyEngine().apply(new OracleSession(target.connection()),plan,verified,new FaultJournal(run.journal,RunState.COMMITTED),run.guard);
            assertEquals(ApplyOutcome.COMMITTED,result.outcome());assertFalse(result.journalRecorded());assertEquals(RunState.READY_TO_COMMIT,run.journal.state());
        }
        var recovered=new RunRecovery().load(path,recoveryKeys);assertEquals(RunState.COMMIT_UNKNOWN,recovered.state());assertEquals(plan.rows().size(),recovered.mappings().size());
        try(var reader=new OracleTestFixture()) {
            var report=new Reconciler().inspect(new OracleSession(reader.connection()),recovered);
            assertEquals(ReconciliationReport.Observation.OBSERVED_AFTER,report.observation(),report.toString());assertEquals(RunState.COMMIT_UNKNOWN,report.runState());
        }
        assertThrows(IOException.class,()->LocalRunGuard.acquire(path.getParent().resolve("claims"),recovered.binding()));assertAfter();
    }
    @Test void recoversMixedRollbackWithAbsentInsertsAndRequiresNewPlan()throws Exception {
        Path path;
        try(var target=new OracleTestFixture();var run=run()) {
            path=directory.resolve(run.journal.binding().runId().toString()).resolve("run.odtj");
            var result=new ApplyEngine().apply(new OracleSession(target.connection()),plan,verified,new FaultJournal(run.journal),run.guard);
            assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());assertEquals(RunState.ROLLED_BACK,run.journal.state());
        }
        var recovered=new RunRecovery().load(path,recoveryKeys);assertEquals(RunState.ROLLED_BACK,recovered.state());
        try(var reader=new OracleTestFixture()) {
            var report=new Reconciler().inspect(new OracleSession(reader.connection()),recovered);
            assertEquals(ReconciliationReport.Observation.OBSERVED_BEFORE,report.observation(),report.toString());assertEquals(RunState.ROLLED_BACK,report.runState());
        }
        assertThrows(IOException.class,()->LocalRunGuard.acquire(path.getParent().resolve("claims"),recovered.binding()));assertBefore();
    }
    @Test void partiallyChangedCommittedTargetRemainsUnresolved()throws Exception {
        Path path;
        try(var target=new OracleTestFixture();var run=run()) {
            path=directory.resolve(run.journal.binding().runId().toString()).resolve("run.odtj");
            assertEquals(ApplyOutcome.COMMITTED,new ApplyEngine().apply(new OracleSession(target.connection()),plan,verified,run.journal,run.guard).outcome());
        }
        fixture.execute("DELETE FROM "+q("_TC")+" WHERE CODE='C10'");fixture.connection().commit();
        var recovered=new RunRecovery().load(path,recoveryKeys);
        try(var reader=new OracleTestFixture()) {
            var report=new Reconciler().inspect(new OracleSession(reader.connection()),recovered);
            assertEquals(ReconciliationReport.Observation.AMBIGUOUS,report.observation());assertEquals(RunState.COMMITTED,report.runState());
        }
        assertEquals("2",scalar("SELECT COUNT(*) FROM "+q("_TP")));assertEquals("1",scalar("SELECT COUNT(*) FROM "+q("_TC")));
    }
    private TableProfile definition(String source,String target,String sequence)throws Exception {
        var metadata=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table(source)).orElseThrow();
        var columns=metadata.columns().values().stream().sorted(Comparator.comparingInt(ColumnMetadata::ordinal)).map(c->new ColumnRule(c.name(),new OracleCapabilities().supportedType(c).orElseThrow(),c.nullable(),true,false,false)).toList();
        return new TableProfile(fixture.table(source),fixture.table(target),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),columns,List.of("CODE"),new IdStrategy(sequence==null?IdStrategyType.PRESERVE:IdStrategyType.SEQUENCE,sequence==null?null:fixture.table(sequence)));
    }
    private Run run()throws Exception {
        var binding=RunBinding.from(UUID.randomUUID(),plan);var workspace=directory.resolve(binding.runId().toString());
        var guard=LocalRunGuard.acquire(workspace.resolve("claims"),binding);
        try{return new Run(EncryptedRunJournal.create(workspace.resolve("run.odtj"),binding,recoveryKeys.recipient("recipient"),recoveryKeys.signing("sender")),guard);}
        catch(Exception error){guard.close();throw error;}
    }
    private void assertBefore()throws Exception {
        assertEquals("1",scalar("SELECT COUNT(*) FROM "+q("_TP")));assertEquals("1",scalar("SELECT COUNT(*) FROM "+q("_TC")));assertEquals("before update",scalar("SELECT NOTE FROM "+q("_TU")+" WHERE ID=93"));
        assertEquals("0001",scalar("SELECT RAWTOHEX(DBMS_LOB.SUBSTR(B,2,1)) FROM "+q("_TU")+" WHERE ID=93"));
    }
    private void assertAfter()throws Exception {
        assertEquals("2",scalar("SELECT COUNT(*) FROM "+q("_TP")));assertEquals("2",scalar("SELECT COUNT(*) FROM "+q("_TC")));
        assertEquals("1",scalar("SELECT COUNT(*) FROM "+q("_TC")+" C JOIN "+q("_TP")+" P ON C.P_ID=P.ID WHERE C.CODE='C10' AND P.CODE='P2' AND P.ID<>2"));
        assertEquals("keep parent",scalar("SELECT NOTE FROM "+q("_TP")+" WHERE ID=90"));assertEquals("90",scalar("SELECT P_ID FROM "+q("_TC")+" WHERE ID=900"));
        assertEquals("new update",scalar("SELECT NOTE FROM "+q("_TU")+" WHERE ID=93"));assertEquals("1234",scalar("SELECT RAWTOHEX(DBMS_LOB.SUBSTR(B,2,1)) FROM "+q("_TU")+" WHERE ID=93"));
        assertEquals("AAFF",scalar("SELECT RAWTOHEX(DBMS_LOB.SUBSTR(B,2,1)) FROM "+q("_TC")+" WHERE CODE='C10'"));
    }
    private String scalar(String sql)throws Exception {try(var query=fixture.connection().prepareStatement(sql);var rows=query.executeQuery()){assertTrue(rows.next());return rows.getString(1);}}
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
    /**
     * Her testin gerçek şifreli günlüğü ve yerel kilidini birlikte kapatır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Run(EncryptedRunJournal journal,LocalRunGuard guard) implements AutoCloseable {
        @Override public void close()throws IOException {try{journal.close();}finally{guard.close();}}
    }
    /**
     * Gerçek JDBC çağrılarını sayar ve gerçek işlemden sonra yanıt kaybı veya satır sayısı hatası üretir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class Monitor implements InvocationHandler {
        final Connection real;final List<String> sql=new ArrayList<>();int commits,rollbacks;boolean loseCommitResponse,loseRollbackResponse,wrongAffectedRows,insertExecuted,failBeginClose,wrongUpdateCount,updateExecuted;
        SqlAction beforeInsert,beforeLock;String insertTarget,lockTarget;
        Monitor(Connection real){this.real=real;}
        Connection connection(){return (Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Connection.class},this);}
        @Override public Object invoke(Object proxy,Method method,Object[] args)throws Throwable {
            try {
                if(method.getName().equals("commit")){commits++;real.commit();if(loseCommitResponse)throw new SQLException("Injected response loss",null,17002);return null;}
                if(method.getName().equals("rollback")){rollbacks++;real.rollback();if(loseRollbackResponse)throw new SQLException("Injected rollback response loss",null,17002);return null;}
                if(method.getName().equals("prepareStatement")&&args[0] instanceof String text) {
                    sql.add(text);var statement=(PreparedStatement)method.invoke(real,args);
                    return Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{PreparedStatement.class},(p,m,a)->{
                        try{
                            if(m.getName().startsWith("execute")&&text.startsWith("INSERT ")&&beforeInsert!=null&&text.contains(insertTarget)){var action=beforeInsert;beforeInsert=null;action.run();}
                            if(m.getName().startsWith("execute")&&text.contains(" FOR UPDATE")&&beforeLock!=null&&text.contains(lockTarget)){var action=beforeLock;beforeLock=null;action.run();}
                            Object value=m.invoke(statement,a);
                            if(m.getName().equals("executeUpdate")&&text.startsWith("INSERT ")){insertExecuted=true;if(wrongAffectedRows)return 0;}
                            if(m.getName().equals("executeUpdate")&&text.startsWith("UPDATE ")){updateExecuted=true;if(wrongUpdateCount)return 0;}
                            if(m.getName().equals("close")&&text.startsWith("SET TRANSACTION")&&failBeginClose)throw new SQLException("Injected begin statement close failure");return value;
                        }
                        catch(InvocationTargetException error){throw error.getCause();}
                    });
                }
                return method.invoke(real,args);
            }catch(InvocationTargetException error){throw error.getCause();}
        }
    }
    /**
     * Gerçek günlüğün commit öncesi kalıcı yazım sınırında hata vererek motorun rollback davranışını sınar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record FaultJournal(RunJournal delegate,RunState failAt) implements RunJournal {
        FaultJournal(RunJournal delegate){this(delegate,RunState.READY_TO_COMMIT);}
        public RunBinding binding(){return delegate.binding();}public RunState state(){return delegate.state();}
        public void appendDurable(RunEvent event)throws IOException {if(event instanceof RunEvent.State change&&change.state()==failAt)throw new IOException("Injected journal write failure");delegate.appendDurable(event);}
        public void close()throws IOException {delegate.close();}
    }
    /**
     * İki gerçek Oracle oturumunun belirli SQL sınırında yarışmasını sağlar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    @FunctionalInterface private interface SqlAction {void run()throws SQLException;}
    /**
     * İlk gerçek sonuç kaydından sonra aynı transaction içindeki daha sonraki veri değişimini üretir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class SideEffectJournal implements RunJournal {
        private final RunJournal delegate;private final SqlAction action;private boolean changed;
        SideEffectJournal(RunJournal delegate,SqlAction action){this.delegate=delegate;this.action=action;}
        public RunBinding binding(){return delegate.binding();}public RunState state(){return delegate.state();}
        public void appendDurable(RunEvent event)throws IOException {
            delegate.appendDurable(event);
            if(!changed&&event instanceof RunEvent.RowResult){changed=true;try{action.run();}catch(SQLException error){throw new IOException("Fixture side effect failed");}}
        }
        public void close()throws IOException {delegate.close();}
    }
}
