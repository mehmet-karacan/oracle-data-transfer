package datatransfer.execution;

import datatransfer.archive.*;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.recovery.*;
import datatransfer.selection.SelectionPlanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer farklı kolon seçimlerinin aynı hedef tabloya aktarımını ve son kontrol kapsamını sınar.
 * İki kaynak ve tek hedef tablo yalnız bu test için gerçek Oracle üzerinde oluşturulur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class ApplyProjectionIT {
    @TempDir Path directory;
    @Test void finalVerificationUsesEachSourcesSelectedColumns()throws Exception {
        transfer(true);
    }
    @Test void deferredHeapSegmentIsReportedBeforeAnyInsertCanMaterializeIt()throws Exception {
        transfer(false);
    }
    private void transfer(boolean materialized)throws Exception {
        try(var fixture=new OracleTestFixture();var target=new OracleTestFixture()) {
            fixture.createTable("_A","ID NUMBER PRIMARY KEY,NOTE_A VARCHAR2(20 CHAR)");fixture.createTable("_B","ID NUMBER PRIMARY KEY,NOTE_B VARCHAR2(20 CHAR)");
            String targetColumns="ID NUMBER PRIMARY KEY,NOTE_A VARCHAR2(20 CHAR),NOTE_B VARCHAR2(20 CHAR)";
            if(materialized)fixture.createTableWithImmediateSegments("_T",targetColumns);else fixture.createTableWithDeferredSegments("_T",targetColumns);
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_A"))+" VALUES(1,'first')");fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_B"))+" VALUES(2,'second')");fixture.connection().commit();
            for(String suffix:List.of("_A","_B","_T"))fixture.awaitFlashbackReady(suffix);
            var tables=new ArrayList<TableProfile>();
            for(String suffix:List.of("_A","_B"))tables.add(new TableProfile(fixture.table(suffix),fixture.table("_T"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),
                List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,false),new ColumnRule("NOTE"+suffix,OracleType.VARCHAR2,true,true,false,false)),List.of(),new IdStrategy(IdStrategyType.PRESERVE,null)));
            var roots=tables.stream().map(t->new RootSelection(t.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())).toList();
            var profile=new Profile(1,"shared-target-projections",tables,roots,List.of(),TransferLimits.defaults());var session=new OracleSession(fixture.connection());var packageKeys=new ArchiveTestKeys();var path=directory.resolve("projection.odtp");
            try(var selected=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selected,packageKeys.recipient("recipient"),packageKeys.signing("sender"),path);}
            try(var verified=new PackageVerifier().verify(path,packageKeys)) {
                var preview=new ConflictScanner().preview(session,verified,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));
                var choices=preview.rows().keySet().stream().map(id->new RowDecision(id,DecisionAction.INSERT_PRESERVE,null,Set.of(),Set.of())).toList();
                var plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,choices),profile,verified);var binding=RunBinding.from(UUID.randomUUID(),plan);var recoveryKeys=new ArchiveTestKeys();
                try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(directory.resolve("projection.odtj"),binding,recoveryKeys.recipient("recipient"),recoveryKeys.signing("sender"))) {
                    var result=new ApplyEngine().apply(new OracleSession(target.connection()),plan,verified,journal,guard);
                    if(materialized)assertEquals(ApplyOutcome.COMMITTED,result.outcome(),result.failureCode());
                    else {assertEquals(ApplyOutcome.ROLLED_BACK,result.outcome());assertEquals("TARGET_SEGMENT_NOT_READY",result.failureCode());}
                }
            }
            if(!materialized) {
                try(var query=fixture.connection().prepareStatement("SELECT SEGMENT_CREATED FROM ALL_TABLES WHERE OWNER=? AND TABLE_NAME=?")) {
                    query.setString(1,fixture.owner);query.setString(2,fixture.table("_T").name());try(var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("NO",rows.getString(1));}
                }
                return;
            }
            try(var query=fixture.connection().prepareStatement("SELECT ID,NOTE_A,NOTE_B FROM "+fixture.qualified(fixture.table("_T"))+" ORDER BY ID");var rows=query.executeQuery()) {
                assertTrue(rows.next());assertEquals(1,rows.getInt(1));assertEquals("first",rows.getString(2));assertNull(rows.getString(3));
                assertTrue(rows.next());assertEquals(2,rows.getInt(1));assertNull(rows.getString(2));assertEquals("second",rows.getString(3));assertFalse(rows.next());
            }
        }
    }
}
