package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.conflict.*;
import datatransfer.oracle.*;
import datatransfer.archive.*;
import datatransfer.selection.SelectionPlanner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer karar planını gerçek Oracle önizlemesi ve imzalı paket üzerinden doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DecisionPlannerIT {
    @TempDir static Path directory;
    private OracleTestFixture fixture;
    private OracleSession session;
    private ArchiveTestKeys keys;
    private Profile profile;
    private Path archive;
    @BeforeAll void setup()throws Exception {
        fixture=new OracleTestFixture();session=new OracleSession(fixture.connection());keys=new ArchiveTestKeys();
        String parent="ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(40 CHAR)";
        fixture.createTable("_SP",parent);fixture.createTable("_TP",parent);
        fixture.createTable("_SC","ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,P_ID NUMBER,NOTE VARCHAR2(40 CHAR),FOREIGN KEY(P_ID) REFERENCES "+q("_SP")+"(ID)");
        fixture.createTable("_TC","ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,P_ID NUMBER,NOTE VARCHAR2(40 CHAR),FOREIGN KEY(P_ID) REFERENCES "+q("_TP")+"(ID)");
        fixture.createTable("_OUTSIDE","ID NUMBER PRIMARY KEY,P_CODE VARCHAR2(30 CHAR),FOREIGN KEY(P_CODE) REFERENCES "+q("_TP")+"(CODE)");
        fixture.createSequence("_PSQ");fixture.createSequence("_CSQ");
        fixture.execute("INSERT INTO "+q("_SP")+" VALUES(1,'P1','new parent')");fixture.execute("INSERT INTO "+q("_TP")+" VALUES(90,'P1','old parent')");
        fixture.execute("INSERT INTO "+q("_SC")+" VALUES(10,'C10',1,NULL)");fixture.execute("INSERT INTO "+q("_SC")+" VALUES(11,'C11',1,'new child')");
        fixture.execute("INSERT INTO "+q("_TC")+" VALUES(190,'C10',90,'old child')");fixture.connection().commit();
        for(String suffix:List.of("_SP","_TP","_SC","_TC"))fixture.awaitFlashbackReady(suffix);
        profile=profile(List.of(definition("_SP","_TP","_PSQ"),definition("_SC","_TC","_CSQ")));archive=export(profile,"base.odtp");
    }
    @AfterAll void cleanup()throws Exception{if(fixture!=null)fixture.close();}
    @Test void buildsAnImmutablePlanWithParentRemappingAndOnlyKeyProjections()throws Exception {
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=preview(verified,profile);var decisions=choices(preview,Map.of());var plan=new DecisionPlanner().build(preview,decisions,profile,verified);
            assertEquals(3,plan.rows().size());assertEquals(2,plan.dependencies().edges().size());assertEquals(verified.manifest().packageId(),plan.packageId());
            var child=id(preview,"_SC","11");assertTrue(plan.potentialChanges().get(child).containsAll(Set.of("ID","P_ID")));
            assertTrue(plan.keyRows().values().stream().noneMatch(r->r.values().containsKey("NOTE")));
            plan.requireCurrent(preview,decisions,verified);assertThrows(UnsupportedOperationException.class,()->plan.rows().clear());
            assertFalse(plan.toString().contains("P1"));assertFalse(plan.toString().contains("old child"));
        }
    }
    @Test void skipExcludeRecomputesDependencies()throws Exception {
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=preview(verified,profile);var parent=id(preview,"_SP","1");
            assertFailure("EXCLUDED_PARENT",()->new DecisionPlanner().build(preview,choices(preview,Map.of(parent,new RowDecision(parent,DecisionAction.SKIP_EXCLUDE,null,Set.of(),Set.of()))),profile,verified));
        }
    }
    @Test void sharedParentIsNotBlindlyExcluded()throws Exception {
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=preview(verified,profile);var existing=id(preview,"_SC","10");
            var plan=new DecisionPlanner().build(preview,choices(preview,Map.of(existing,new RowDecision(existing,DecisionAction.SKIP_EXCLUDE,null,Set.of(),Set.of()))),profile,verified);
            assertEquals(DecisionAction.SKIP_REUSE,plan.rows().get(id(preview,"_SP","1")).action());assertEquals(DecisionAction.INSERT_NEW,plan.rows().get(id(preview,"_SC","11")).action());
        }
    }
    @Test void nullOverwriteRequiresExplicitChoice()throws Exception {
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=preview(verified,profile);var existing=id(preview,"_SC","10");var target=preview.rows().get(existing).match().candidates().getFirst().target();
            assertFailure("NULL_OVERWRITE_REQUIRED",()->new DecisionPlanner().build(preview,choices(preview,Map.of(existing,new RowDecision(existing,DecisionAction.UPDATE,target,Set.of("NOTE"),Set.of()))),profile,verified));
        }
    }
    @Test void cannotUpdateReferencedKeyOutsideTheProfile()throws Exception {
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=preview(verified,profile);var parent=id(preview,"_SP","1");var target=preview.rows().get(parent).match().candidates().getFirst().target();
            assertFailure("PROTECTED_UPDATE_COLUMN",()->new DecisionPlanner().build(preview,choices(preview,Map.of(parent,new RowDecision(parent,DecisionAction.UPDATE,target,Set.of("CODE"),Set.of()))),profile,verified));
        }
    }
    @Test void newIdDoesNotHideUniqueCollision()throws Exception {
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=preview(verified,profile);var parent=id(preview,"_SP","1");
            assertFailure("UNIQUE_COLLISION",()->new DecisionPlanner().build(preview,choices(preview,Map.of(parent,new RowDecision(parent,DecisionAction.INSERT_NEW,null,Set.of(),Set.of()))),profile,verified));
        }
    }
    @Test void preservingAnUnusedIdStillRejectsUnchangedBusinessKeyCollision()throws Exception {
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=preview(verified,profile);var parent=id(preview,"_SP","1");
            assertFailure("PRESERVE_COLLISION",()->new DecisionPlanner().build(preview,choices(preview,Map.of(parent,new RowDecision(parent,DecisionAction.INSERT_PRESERVE,null,Set.of(),Set.of()))),profile,verified));
        }
    }
    @Test void changedDecisionInvalidatesPlanAndMissingChoicesAreRejected()throws Exception {
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=preview(verified,profile);var decisions=choices(preview,Map.of());var plan=new DecisionPlanner().build(preview,decisions,profile,verified);
            assertThrows(IllegalArgumentException.class,()->plan.requireCurrent(preview,DecisionSet.bind(preview,2,decisions.rows()),verified));
            assertFailure("DECISION_REQUIRED",()->new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,decisions.rows().subList(0,1)),profile,verified));
        }
    }
    @Test void missingMappedTargetForeignKeyBlocksInsert()throws Exception {
        var constraint=new OracleMetadataReader().inspectTable(session,fixture.table("_TC")).orElseThrow().constraints().stream().filter(c->c.type().equals("R")).findFirst().orElseThrow();
        fixture.execute("ALTER TABLE "+q("_TC")+" DROP CONSTRAINT "+OracleIdentifier.quote(constraint.name()));
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=preview(verified,profile);assertFailure("TARGET_REFERENCE_MISMATCH",()->new DecisionPlanner().build(preview,choices(preview,Map.of()),profile,verified));
        } finally {fixture.execute("ALTER TABLE "+q("_TC")+" ADD CONSTRAINT "+OracleIdentifier.quote(constraint.name())+" FOREIGN KEY(P_ID) REFERENCES "+q("_TP")+"(ID)");}
    }
    @Test void incomingUniqueCollisionIsRejectedEvenWhenTargetHasNeitherRow()throws Exception {
        fixture.createTable("_SX","ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(40 CHAR)");
        fixture.execute("INSERT INTO "+q("_SX")+" VALUES(99,'NEW_DUP','second source')");fixture.execute("INSERT INTO "+q("_SP")+" VALUES(2,'NEW_DUP','first source')");fixture.connection().commit();fixture.awaitFlashbackReady("_SX");
        try {
            var tables=new ArrayList<>(profile.tables());tables.add(definition("_SX","_TP","_PSQ"));var multiple=profile(tables);var path=export(multiple,"duplicates.odtp");
            try(var verified=new PackageVerifier().verify(path,keys)) {
                var preview=preview(verified,multiple);assertFailure("INCOMING_UNIQUE_COLLISION",()->new DecisionPlanner().build(preview,choices(preview,Map.of()),multiple,verified));
            }
        } finally {fixture.execute("DELETE FROM "+q("_SP")+" WHERE ID=2");fixture.connection().commit();}
    }
    @Test void sharedTargetRequiresExplicitExclusionOrIndependentNewKey()throws Exception {
        for(String suffix:List.of("_MA","_MB","_MT"))fixture.createTable(suffix,"ID NUMBER PRIMARY KEY,NOTE VARCHAR2(40 CHAR)");
        fixture.execute("INSERT INTO "+q("_MA")+" VALUES(1,'first')");fixture.execute("INSERT INTO "+q("_MB")+" VALUES(1,'second')");fixture.execute("INSERT INTO "+q("_MT")+" VALUES(1,'existing')");fixture.connection().commit();
        for(String suffix:List.of("_MA","_MB","_MT"))fixture.awaitFlashbackReady(suffix);
        var p=profile(List.of(definition("_MA","_MT","_PSQ",List.of("ID")),definition("_MB","_MT","_PSQ",List.of("ID"))));
        try(var verified=new PackageVerifier().verify(export(p,"shared.odtp"),keys)) {
            var preview=preview(verified,p);var second=id(preview,"_MB","1");
            assertTrue(preview.rows().values().stream().allMatch(r->r.match().reason()==MatchResolution.Reason.SHARED_TARGET));
            assertFailure("AMBIGUOUS_MATCH",()->new DecisionPlanner().build(preview,choices(preview,Map.of()),p,verified));
            var excluded=new RowDecision(second,DecisionAction.SKIP_EXCLUDE,null,Set.of(),Set.of());
            var plan=new DecisionPlanner().build(preview,choices(preview,Map.of(second,excluded)),p,verified);
            assertEquals(MatchResolution.Status.VERIFIED,plan.matches().get(id(preview,"_MA","1")).status());
            var inserted=new RowDecision(second,DecisionAction.INSERT_NEW,null,Set.of(),Set.of());
            plan=new DecisionPlanner().build(preview,choices(preview,Map.of(second,inserted)),p,verified);
            assertEquals(Set.of("ID"),plan.potentialChanges().get(second));
            assertEquals(DecisionAction.SKIP_REUSE,plan.rows().get(id(preview,"_MA","1")).action());
        }
    }
    @Test void nullableUniqueCollisionSkipsOnlyAllNullTuple()throws Exception {
        for(String suffix:List.of("_NA","_NB","_NT"))fixture.createTable(suffix,"ID NUMBER PRIMARY KEY,K1 NUMBER,K2 NUMBER,UNIQUE(K1,K2)");
        fixture.execute("INSERT INTO "+q("_NA")+" VALUES(1,7,NULL)");fixture.execute("INSERT INTO "+q("_NB")+" VALUES(2,7,NULL)");fixture.connection().commit();
        for(String suffix:List.of("_NA","_NB","_NT"))fixture.awaitFlashbackReady(suffix);
        var p=profile(List.of(definition("_NA","_NT","_PSQ",List.of("ID")),definition("_NB","_NT","_PSQ",List.of("ID"))));
        try(var verified=new PackageVerifier().verify(export(p,"nullable-collision.odtp"),keys)) {
            var preview=preview(verified,p);assertFailure("INCOMING_UNIQUE_COLLISION",()->new DecisionPlanner().build(preview,choices(preview,Map.of()),p,verified));
        }
        fixture.execute("UPDATE "+q("_NA")+" SET K1=NULL");fixture.execute("UPDATE "+q("_NB")+" SET K1=NULL");fixture.connection().commit();
        try(var verified=new PackageVerifier().verify(export(p,"all-null.odtp"),keys)) {
            var preview=preview(verified,p);assertEquals(2,new DecisionPlanner().build(preview,choices(preview,Map.of()),p,verified).rows().size());
        }
    }
    @Test void sharedGeneratedParentStillCollidesInChildUniqueKey()throws Exception {
        fixture.createTable("_GP","ID NUMBER PRIMARY KEY");fixture.createTable("_GQ","ID NUMBER PRIMARY KEY");
        for(String suffix:List.of("_GA","_GB"))fixture.createTable(suffix,"ID NUMBER PRIMARY KEY,P_ID NUMBER NOT NULL UNIQUE,FOREIGN KEY(P_ID) REFERENCES "+q("_GP")+"(ID)");
        fixture.createTable("_GT","ID NUMBER PRIMARY KEY,P_ID NUMBER NOT NULL UNIQUE,FOREIGN KEY(P_ID) REFERENCES "+q("_GQ")+"(ID)");
        fixture.execute("INSERT INTO "+q("_GP")+" VALUES(1)");fixture.execute("INSERT INTO "+q("_GA")+" VALUES(10,1)");fixture.execute("INSERT INTO "+q("_GB")+" VALUES(20,1)");fixture.connection().commit();
        for(String suffix:List.of("_GP","_GQ","_GA","_GB","_GT"))fixture.awaitFlashbackReady(suffix);
        var p=profile(List.of(definition("_GP","_GQ","_PSQ",List.of("ID")),definition("_GA","_GT","_CSQ",List.of("ID")),definition("_GB","_GT","_CSQ",List.of("ID"))));
        try(var verified=new PackageVerifier().verify(export(p,"generated-parent.odtp"),keys)) {
            var preview=preview(verified,p);assertFailure("INCOMING_UNIQUE_COLLISION",()->new DecisionPlanner().build(preview,choices(preview,Map.of()),p,verified));
        }
    }
    @Test void extraTargetForeignKeyRequiresExplicitSourceMapping()throws Exception {
        fixture.createTable("_REF","NOTE VARCHAR2(40 CHAR) PRIMARY KEY");fixture.execute("INSERT INTO "+q("_REF")+" VALUES('old child')");fixture.execute("INSERT INTO "+q("_REF")+" VALUES('new child')");fixture.connection().commit();
        String constraint=OracleIdentifier.quote(fixture.table("_TC_NOTE_FK").name());
        fixture.execute("ALTER TABLE "+q("_TC")+" ADD CONSTRAINT "+constraint+" FOREIGN KEY(NOTE) REFERENCES "+q("_REF")+"(NOTE)");fixture.awaitFlashbackReady("_TC");
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=preview(verified,profile);assertFailure("TARGET_REFERENCE_NOT_MAPPED",()->new DecisionPlanner().build(preview,choices(preview,Map.of()),profile,verified));
        } finally {fixture.execute("ALTER TABLE "+q("_TC")+" DROP CONSTRAINT "+constraint);fixture.awaitFlashbackReady("_TC");}
    }
    @Test void logicalCompositeRelationProtectsParentAndRequiresWholeChildTuple()throws Exception {
        for(String suffix:List.of("_LP","_LQ"))fixture.createTable(suffix,"ID NUMBER PRIMARY KEY,K1 NUMBER NOT NULL,K2 NUMBER NOT NULL,UNIQUE(K1,K2)");
        for(String suffix:List.of("_LC","_LT"))fixture.createTable(suffix,"ID NUMBER PRIMARY KEY,A NUMBER,B NUMBER");
        fixture.execute("INSERT INTO "+q("_LP")+" VALUES(1,7,8)");fixture.execute("INSERT INTO "+q("_LQ")+" VALUES(90,7,8)");
        fixture.execute("INSERT INTO "+q("_LC")+" VALUES(10,7,8)");fixture.execute("INSERT INTO "+q("_LT")+" VALUES(10,7,8)");fixture.connection().commit();
        for(String suffix:List.of("_LP","_LQ","_LC","_LT"))fixture.awaitFlashbackReady(suffix);
        var base=profile(List.of(definition("_LP","_LQ","_PSQ",List.of("K1","K2")),definition("_LC","_LT","_CSQ",List.of("ID"))));
        var relation=new Relation("logical-pair",fixture.table("_LC"),List.of("A","B"),fixture.table("_LP"),List.of("K1","K2"),RelationDirection.CHILD_TO_PARENT,RelationKind.LOGICAL);
        var p=new Profile(base.profileVersion(),base.name(),base.tables(),base.roots(),List.of(relation),base.limits());
        try(var verified=new PackageVerifier().verify(export(p,"logical-pair.odtp"),keys)) {
            var preview=preview(verified,p);var parent=id(preview,"_LP","1");var child=id(preview,"_LC","10");
            var parentTarget=preview.rows().get(parent).match().candidates().getFirst().target();var childTarget=preview.rows().get(child).match().candidates().getFirst().target();
            assertFailure("PROTECTED_UPDATE_COLUMN",()->new DecisionPlanner().build(preview,choices(preview,Map.of(parent,new RowDecision(parent,DecisionAction.UPDATE,parentTarget,Set.of("K1"),Set.of()))),p,verified));
            assertFailure("PARTIAL_FK_UPDATE",()->new DecisionPlanner().build(preview,choices(preview,Map.of(child,new RowDecision(child,DecisionAction.UPDATE,childTarget,Set.of("A"),Set.of()))),p,verified));
            var plan=new DecisionPlanner().build(preview,choices(preview,Map.of(child,new RowDecision(child,DecisionAction.UPDATE,childTarget,Set.of("A","B"),Set.of()))),p,verified);
            assertEquals(1,plan.dependencies().edges().size());assertEquals(RelationKind.LOGICAL,plan.dependencies().edges().getFirst().kind());
        }
    }
    private TableProfile definition(String from,String to,String sequence)throws Exception {
        return definition(from,to,sequence,List.of("CODE"));
    }
    private TableProfile definition(String from,String to,String sequence,List<String> matches)throws Exception {
        var metadata=new OracleMetadataReader().inspectTable(session,fixture.table(from)).orElseThrow();
        var columns=metadata.columns().values().stream().map(c->new ColumnRule(c.name(),new OracleCapabilities().supportedType(c).orElseThrow(),c.nullable(),true,false,false)).toList();
        return new TableProfile(fixture.table(from),fixture.table(to),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),columns,matches,new IdStrategy(IdStrategyType.SEQUENCE,fixture.table(sequence)));
    }
    private Profile profile(List<TableProfile> tables) {
        var roots=tables.stream().map(t->new RootSelection(t.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.<List<String>>of())).toList();
        return new Profile(1,"decision-planner",tables,roots,List.of(),TransferLimits.defaults());
    }
    private Path export(Profile profile,String name)throws Exception {
        var path=directory.resolve(name);try(var selection=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),path);}return path;
    }
    private Preview preview(VerifiedPackage verified,Profile profile)throws Exception {return new ConflictScanner().preview(session,verified,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));}
    private DecisionSet choices(Preview preview,Map<SourceRowId,RowDecision> overrides)throws Exception {
        var result=new ArrayList<RowDecision>();
        for(var entry:preview.rows().entrySet()) {
            var id=entry.getKey();RowDecision decision;
            if(entry.getValue().match().candidates().isEmpty())decision=new RowDecision(id,DecisionAction.INSERT_NEW,null,Set.of(),Set.of());
            else if(id.table().equals(fixture.table("_SC")))decision=new RowDecision(id,DecisionAction.UPDATE,entry.getValue().match().candidates().getFirst().target(),Set.of("NOTE"),Set.of("NOTE"));
            else decision=new RowDecision(id,DecisionAction.SKIP_REUSE,entry.getValue().match().candidates().getFirst().target(),Set.of(),Set.of());
            result.add(overrides.getOrDefault(id,decision));
        }
        return DecisionSet.bind(preview,1,result);
    }
    private SourceRowId id(Preview preview,String suffix,String id){return preview.rows().keySet().stream().filter(k->k.table().equals(fixture.table(suffix))&&k.key().values().getFirst().value().equals(id)).findFirst().orElseThrow();}
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
    private void assertFailure(String code,org.junit.jupiter.api.function.Executable action){var error=assertThrows(PlanValidationException.class,action);assertTrue(error.issues().stream().anyMatch(i->i.code().equals(code)),()->"Missing issue: "+code+" in "+error.issues());}
}
