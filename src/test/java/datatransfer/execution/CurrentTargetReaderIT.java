package datatransfer.execution;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.archive.*;
import datatransfer.selection.SelectionPlanner;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer hedef ön görüntüsünü gerçek Oracle kilidi ve aynı oturumdaki güncel değerlerle sınar.
 * İkinci bağlantı yalnız bu fixture'ın oluşturduğu hedef tabloya erişir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CurrentTargetReaderIT {
    @TempDir static Path directory;
    private OracleTestFixture fixture;
    private OracleSession session;
    private VerifiedPackage verified;
    private ExecutionPlan plan;
    private MatchCandidate existing;
    @BeforeAll void setup()throws Exception {
        fixture=new OracleTestFixture();session=new OracleSession(fixture.connection());
        String columns="ID NUMBER PRIMARY KEY,CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(40 CHAR),B BLOB";
        fixture.createTable("_S",columns);fixture.createTable("_T",columns);
        fixture.execute("INSERT INTO "+q("_S")+" VALUES(1,'record','incoming',HEXTORAW('0203'))");
        fixture.execute("INSERT INTO "+q("_T")+" VALUES(90,'record','before',HEXTORAW('0001'))");fixture.connection().commit();
        fixture.awaitFlashbackReady("_S");fixture.awaitFlashbackReady("_T");
        var table=new TableProfile(fixture.table("_S"),fixture.table("_T"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,false),new ColumnRule("CODE",OracleType.VARCHAR2,false,true,false,false),new ColumnRule("NOTE",OracleType.VARCHAR2,true,true,false,false),new ColumnRule("B",OracleType.BLOB,true,true,false,false)),List.of("CODE"),new IdStrategy(IdStrategyType.PRESERVE,null));
        var profile=new Profile(1,"current-target",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"1")))),List.of())),List.of(),TransferLimits.defaults());
        var keys=new ArchiveTestKeys();var path=directory.resolve("current.odtp");
        try(var selected=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selected,keys.recipient("recipient"),keys.signing("sender"),path);}
        verified=new PackageVerifier().verify(path,keys);var preview=new ConflictScanner().preview(session,verified,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));
        var id=preview.rows().keySet().iterator().next();existing=preview.rows().get(id).match().candidates().getFirst();
        var choices=DecisionSet.bind(preview,1,List.of(new RowDecision(id,DecisionAction.UPDATE,existing.target(),Set.of("NOTE","B"),Set.of())));
        plan=new DecisionPlanner().build(preview,choices,profile,verified);
    }
    @AfterEach void rollback()throws Exception {if(fixture!=null)fixture.connection().rollback();}
    @AfterAll void cleanup()throws Exception {try{if(verified!=null)verified.close();}finally{if(fixture!=null)fixture.close();}}
    @Test void readsCurrentTransactionInsteadOfThePreviewSnapshot()throws Exception {
        fixture.execute("UPDATE "+q("_T")+" SET NOTE='after' WHERE ID=90");
        var current=new CurrentTargetReader(session,plan).read(existing.target(),false).orElseThrow();
        assertEquals("before",existing.preimage().get("NOTE").value());assertEquals("after",current.get("NOTE").value());
        assertTrue(ColumnDiff.between(existing.target(),"B",existing.preimage().get("B"),current.get("B")).isEmpty());
    }
    @Test void changedScalarOrLobPreimageBlocksTheOldDecision()throws Exception {
        for(String assignment:List.of("NOTE='after'","B=HEXTORAW('AABB')")) {
            fixture.execute("UPDATE "+q("_T")+" SET "+assignment+" WHERE ID=90");
            var reader=new CurrentTargetReader(session,plan);var failure=assertThrows(PlanValidationException.class,()->reader.lockAndVerify(existing));
            assertTrue(failure.issues().stream().anyMatch(i->i.code().equals("STALE_TARGET_PREIMAGE")));fixture.connection().rollback();
        }
    }
    @Test void deletedTargetCannotPassPreimageVerification()throws Exception {
        fixture.execute("DELETE FROM "+q("_T")+" WHERE ID=90");
        var reader=new CurrentTargetReader(session,plan);assertTrue(reader.read(existing.target(),false).isEmpty());
        assertThrows(PlanValidationException.class,()->reader.lockAndVerify(existing));
    }
    @Test void verificationKeepsTheRowLockedUntilCallerRollsBack()throws Exception {
        var current=new CurrentTargetReader(session,plan).lockAndVerify(existing);assertEquals("before",current.get("NOTE").value());
        try(var second=new OracleTestFixture();var query=second.connection().prepareStatement("SELECT ID FROM "+q("_T")+" WHERE ID=90 FOR UPDATE NOWAIT")) {
            var failure=assertThrows(SQLException.class,query::executeQuery);assertEquals(54,failure.getErrorCode());
            fixture.connection().rollback();try(var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(90,rows.getInt(1));}
        }
    }
    @Test void rejectsTargetsAndKeyShapesOutsideThePlan()throws Exception {
        var reader=new CurrentTargetReader(session,plan);
        assertThrows(IllegalArgumentException.class,()->reader.read(new TargetRowId(fixture.table("_S"),existing.target().key()),false));
        var wrong=new TargetRowId(existing.target().table(),new KeyTuple(List.of("CODE"),List.of(new OracleValue(OracleType.VARCHAR2,"record"))));
        assertThrows(IllegalArgumentException.class,()->reader.read(wrong,false));
    }
    @Test void callerCannotReplaceTheApprovedPreimageWithCurrentValues()throws Exception {
        fixture.execute("UPDATE "+q("_T")+" SET NOTE='after' WHERE ID=90");var reader=new CurrentTargetReader(session,plan);
        var forged=new MatchCandidate(existing.target(),existing.rule(),reader.read(existing.target(),false).orElseThrow());
        assertThrows(IllegalArgumentException.class,()->reader.lockAndVerify(forged));
    }
    @Test void rejectsAutocommitInsteadOfReleasingTheVerificationLock()throws Exception {
        fixture.connection().setAutoCommit(true);
        try{assertThrows(IllegalArgumentException.class,()->new CurrentTargetReader(session,plan));}
        finally{fixture.connection().setAutoCommit(false);}
    }
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
}
