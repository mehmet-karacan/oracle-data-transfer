package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.archive.*;
import datatransfer.selection.SelectionPlanner;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer birleşik CHAR anahtarını gerçek parent eşlemesi ve Oracle boşluk dolgusu ile sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class PreservedCharKeyIT {
    @TempDir Path directory;
    @Test void preservesCompositeKeyWhenOnlyParentCharPaddingChanges()throws Exception {exercise("A");}
    @Test void rejectsPreserveWhenParentCharIdentityReallyChanges()throws Exception {exercise("B");}
    private void exercise(String targetId)throws Exception {
        try(var fixture=new OracleTestFixture()) {
            var session=new OracleSession(fixture.connection());
            fixture.createTable("_SP","ID CHAR(4 CHAR) PRIMARY KEY,CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE");
            fixture.createTable("_TP","ID CHAR(8 CHAR) PRIMARY KEY,CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE");
            fixture.createTable("_SC","P_ID CHAR(4 CHAR) NOT NULL,LINE_NO NUMBER NOT NULL,TAG CHAR(4 CHAR) NOT NULL,PRIMARY KEY(P_ID,LINE_NO,TAG),FOREIGN KEY(P_ID) REFERENCES "+fixture.qualified(fixture.table("_SP"))+"(ID)");
            fixture.createTable("_TC","P_ID CHAR(8 CHAR) NOT NULL,LINE_NO NUMBER NOT NULL,TAG CHAR(8 CHAR) NOT NULL,PRIMARY KEY(P_ID,LINE_NO,TAG),FOREIGN KEY(P_ID) REFERENCES "+fixture.qualified(fixture.table("_TP"))+"(ID)");
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_SP"))+" VALUES('A','parent')");
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_TP"))+" VALUES('"+targetId+"','parent')");
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_SC"))+" VALUES('A',1,'X')");fixture.connection().commit();
            for(String suffix:List.of("_SP","_TP","_SC","_TC"))fixture.awaitFlashbackReady(suffix);
            var p=new TableProfile(fixture.table("_SP"),fixture.table("_TP"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(column("ID",OracleType.CHAR),column("CODE",OracleType.VARCHAR2)),List.of("CODE"),new IdStrategy(IdStrategyType.PRESERVE,null));
            var c=new TableProfile(fixture.table("_SC"),fixture.table("_TC"),new StableKey(KeyKind.PRIMARY_KEY,List.of("P_ID","LINE_NO","TAG")),List.of(column("P_ID",OracleType.CHAR),column("LINE_NO",OracleType.NUMBER),column("TAG",OracleType.CHAR)),List.of(),new IdStrategy(IdStrategyType.COMPOSITE,null));
            var tables=List.of(p,c);var roots=tables.stream().map(t->new RootSelection(t.table(),List.of(new FilterPredicate(t.key().columns().getFirst(),FilterOperator.EQ,List.of(new OracleValue(OracleType.CHAR,"A")))),List.<List<String>>of())).toList();
            var profile=new Profile(1,"preserved-char",tables,roots,List.of(),TransferLimits.defaults());var keys=new ArchiveTestKeys();var path=directory.resolve("char.odtp");
            try(var selection=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),path);}
            try(var verified=new PackageVerifier().verify(path,keys)) {
                var preview=new ConflictScanner().preview(session,verified,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));
                var decisions=preview.rows().entrySet().stream().map(e->e.getKey().table().equals(p.table())?new RowDecision(e.getKey(),DecisionAction.SKIP_REUSE,e.getValue().match().candidates().getFirst().target(),Set.of(),Set.of()):new RowDecision(e.getKey(),DecisionAction.INSERT_PRESERVE,null,Set.of(),Set.of())).toList();
                var plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,decisions),profile,verified);var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,store);for(var id:plan.rows().keySet())allocator.allocate(id);
                var parentId=plan.rows().keySet().stream().filter(id->id.table().equals(p.table())).findFirst().orElseThrow();var childId=plan.rows().keySet().stream().filter(id->id.table().equals(c.table())).findFirst().orElseThrow();
                var rewriter=new ReferenceRewriter();store.record(rewriter.rewrite(verified.readRow(parentId),store).mapping(plan.packageId(),MappingState.REUSED));
                if(targetId.equals("B")){assertThrows(IllegalArgumentException.class,()->rewriter.rewrite(verified.readRow(childId),store));return;}
                var child=rewriter.rewrite(verified.readRow(childId),store);store.record(child.mapping(plan.packageId(),MappingState.ALLOCATED));new OracleInsertWriter(session).insert(child,store,verified);
                try(var query=fixture.connection().prepareStatement("SELECT P_ID,LINE_NO,TAG FROM "+fixture.qualified(fixture.table("_TC")));var rows=query.executeQuery()) {
                    assertTrue(rows.next());assertEquals("A       ",rows.getString(1));assertEquals(1,rows.getInt(2));assertEquals("X       ",rows.getString(3));assertFalse(rows.next());
                }
                assertEquals("A   ",verified.readRow(childId).values().get("P_ID").value());
            }
        }
    }
    private ColumnRule column(String name,OracleType type){return new ColumnRule(name,type,false,true,false,false);}
}
