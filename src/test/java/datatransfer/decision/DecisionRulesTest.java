package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.codec.*;
import datatransfer.conflict.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer kayıt kararlarında yanlış hedef, korunan kolon ve örtük NULL güncellemesini sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class DecisionRulesTest {
    private final DecisionRules rules=new DecisionRules();
    private final TableId sourceTable=new TableId("SRC","RECORDS"),targetTable=new TableId("DST","RECORDS");
    private final SourceRowId source=new SourceRowId(new SourceDatabaseIdentity("SOURCE","SOURCE","PDB"),sourceTable,key("1"));
    private final TargetRowId target=new TargetRowId(targetTable,key("9"));
    @Test void skipReuseRequiresVerifiedMatch() {
        var decision=decision(DecisionAction.SKIP_REUSE,Set.of(),Set.of());
        assertCode("VERIFIED_MATCH_REQUIRED",check(MatchResolution.Status.UNVERIFIED,decision,incoming(null),Set.of()));
        assertTrue(check(MatchResolution.Status.VERIFIED,decision,incoming(null),Set.of()).valid());
    }
    @Test void cannotChooseAnotherTargetBehindThePreview() {
        var wrong=new RowDecision(source,DecisionAction.SKIP_REUSE,new TargetRowId(targetTable,key("12")),Set.of(),Set.of());
        assertCode("TARGET_MISMATCH",check(MatchResolution.Status.VERIFIED,wrong,incoming(null),Set.of()));
    }
    @Test void nullOverwriteRequiresExplicitChoice() {
        assertCode("NULL_OVERWRITE_REQUIRED",check(MatchResolution.Status.VERIFIED,decision(DecisionAction.UPDATE,Set.of("NOTE"),Set.of()),incoming(null),Set.of()));
        assertTrue(check(MatchResolution.Status.VERIFIED,decision(DecisionAction.UPDATE,Set.of("NOTE"),Set.of("NOTE")),incoming(null),Set.of()).valid());
    }
    @Test void emptyLobIsNotNullOverwrite() {
        var values=new HashMap<>(incoming(null).values());
        values.put("B",new EncodedValue(OracleType.BLOB,null,null,new LobReference("empty",0,-1,"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")));
        assertTrue(check(MatchResolution.Status.VERIFIED,decision(DecisionAction.UPDATE,Set.of("B"),Set.of()),new RowEnvelope(1,source,values),Set.of()).valid());
    }
    @Test void cannotUpdateStablePrimaryOrReferencedUniqueKeys() {
        for(String column:List.of("ID","NATURAL"))assertCode("PROTECTED_UPDATE_COLUMN",check(MatchResolution.Status.VERIFIED,decision(DecisionAction.UPDATE,Set.of(column),Set.of()),incoming("new"),Set.of(List.of("NATURAL"))));
    }
    @Test void compositeForeignKeyUpdateRequiresTheWholeTuple() {
        assertCode("PARTIAL_FK_UPDATE",check(MatchResolution.Status.VERIFIED,decision(DecisionAction.UPDATE,Set.of("REF_A"),Set.of()),incoming("new"),Set.of()));
        assertTrue(check(MatchResolution.Status.VERIFIED,decision(DecisionAction.UPDATE,Set.of("REF_A","REF_B"),Set.of()),incoming("new"),Set.of()).valid());
    }
    @Test void exclusionDoesNotGrantWriteOptionsOrResolveAnotherRow() {
        var excluded=new RowDecision(source,DecisionAction.SKIP_EXCLUDE,null,Set.of(),Set.of());
        assertTrue(check(MatchResolution.Status.AMBIGUOUS,excluded,incoming(null),Set.of()).valid());
        assertCode("UNEXPECTED_UPDATE_OPTIONS",check(MatchResolution.Status.AMBIGUOUS,new RowDecision(source,DecisionAction.SKIP_EXCLUDE,null,Set.of("NOTE"),Set.of()),incoming(null),Set.of()));
    }
    @Test void preserveRejectsStableKeyCollisionAndDefersOtherTuplesToPlanAnalysis() {
        var preserve=new RowDecision(source,DecisionAction.INSERT_PRESERVE,null,Set.of(),Set.of());
        var before=preview(MatchResolution.Status.VERIFIED);var candidate=before.match().candidates().getFirst();
        var collision=new MatchCandidate(candidate.target(),new MatchRule(MatchRule.Kind.PRIMARY_KEY,"DST","PK_RECORD",List.of("ID")),candidate.preimage());
        var sameKey=new RowPreview(new MatchResolution(source,MatchResolution.Status.UNVERIFIED,MatchResolution.Reason.NO_BUSINESS_MATCH,List.of(collision)),List.of());
        assertCode("PRESERVE_COLLISION",rules.check(sameKey,incoming("new"),preserve,definition(),metadata(),Set.of()));
        assertTrue(check(MatchResolution.Status.VERIFIED,preserve,incoming("new"),Set.of()).valid());
        assertTrue(check(MatchResolution.Status.NONE,preserve,incoming("new"),Set.of()).valid());
        var fresh=new RowDecision(source,DecisionAction.INSERT_NEW,null,Set.of(),Set.of());
        assertCode("NEW_ID_UNAVAILABLE",check(MatchResolution.Status.NONE,fresh,incoming("new"),Set.of()));
    }
    @Test void arbitraryColumnsAndUnselectedNullPermissionsAreRejected() {
        assertCode("INVALID_UPDATE_COLUMN",check(MatchResolution.Status.VERIFIED,decision(DecisionAction.UPDATE,Set.of("UNKNOWN"),Set.of()),incoming("new"),Set.of()));
        assertCode("INVALID_NULL_OVERWRITE_COLUMNS",check(MatchResolution.Status.VERIFIED,decision(DecisionAction.UPDATE,Set.of("NOTE"),Set.of("B")),incoming("new"),Set.of()));
    }
    private datatransfer.profile.ValidationResult check(MatchResolution.Status status,RowDecision decision,RowEnvelope incoming,Set<List<String>> referenced) {
        return rules.check(preview(status),incoming,decision,definition(),metadata(),referenced);
    }
    private RowPreview preview(MatchResolution.Status status) {
        var values=new HashMap<>(incoming("existing").values());values.put("ID",value(OracleType.NUMBER,"9"));
        values.put("B",new EncodedValue(OracleType.BLOB,null,null,new LobReference("before",1,-1,"00".repeat(32))));
        var candidate=new MatchCandidate(target,new MatchRule(MatchRule.Kind.BUSINESS_KEY,"DST","UQ_NATURAL",List.of("NATURAL")),values);
        var reason=switch(status){case NONE->MatchResolution.Reason.NO_MATCH;case VERIFIED->MatchResolution.Reason.BUSINESS_MATCH;case UNVERIFIED->MatchResolution.Reason.NO_BUSINESS_MATCH;case AMBIGUOUS->MatchResolution.Reason.DIFFERENT_TARGETS;};
        return new RowPreview(new MatchResolution(source,status,reason,status==MatchResolution.Status.NONE?List.of():List.of(candidate)),List.of());
    }
    private RowDecision decision(DecisionAction action,Set<String> columns,Set<String> nulls){return new RowDecision(source,action,target,columns,nulls);}
    private RowEnvelope incoming(String note) {
        return new RowEnvelope(1,source,Map.of("ID",value(OracleType.NUMBER,"1"),"NATURAL",value(OracleType.VARCHAR2,"business"),"NOTE",value(OracleType.VARCHAR2,note),
            "REF_A",value(OracleType.NUMBER,"10"),"REF_B",value(OracleType.NUMBER,"20"),"B",value(OracleType.BLOB,null)));
    }
    private TableProfile definition() {
        var columns=metadata().columns().values().stream().map(c->new ColumnRule(c.name(),OracleType.valueOf(c.dataType()),c.nullable(),true,false,false)).toList();
        return new TableProfile(sourceTable,targetTable,new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),columns,List.of("NATURAL"),new IdStrategy(IdStrategyType.PRESERVE,null));
    }
    private TableMetadata metadata() {
        var columns=new LinkedHashMap<String,ColumnMetadata>();
        for(String name:List.of("ID","NATURAL","NOTE","REF_A","REF_B","B")) {
            String type=name.equals("B")?"BLOB":Set.of("NATURAL","NOTE").contains(name)?"VARCHAR2":"NUMBER";
            columns.put(name,new ColumnMetadata(name,type,null,100,null,null,100,"C",!Set.of("ID","NATURAL").contains(name),columns.size()+1,false,false,false,null,null,false,null,type.equals("VARCHAR2")?"USING_NLS_COMP":null));
        }
        return new TableMetadata(targetTable,false,columns,List.of(new ConstraintMetadata("DST","PK_RECORD","P",List.of("ID"),true,true,false,false,null,List.of(),null),
            new ConstraintMetadata("DST","UQ_NATURAL","U",List.of("NATURAL"),true,true,false,false,null,List.of(),null),
            new ConstraintMetadata("DST","FK_PARENT","R",List.of("REF_A","REF_B"),true,true,false,false,new TableId("DST","PARENT"),List.of("A","B"),"NO ACTION")),List.of(),List.of(),true,true,Set.of(),Set.of("SELECT","INSERT","UPDATE"));
    }
    private KeyTuple key(String id){return new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,id)));}
    private EncodedValue value(OracleType type,String value){return new EncodedValue(type,value,null);}
    private void assertCode(String code,datatransfer.profile.ValidationResult result){assertTrue(result.issues().stream().anyMatch(i->i.code().equals(code)),()->"Missing issue: "+code+" in "+result);}
}
