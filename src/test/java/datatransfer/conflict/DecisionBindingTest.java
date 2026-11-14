package datatransfer.conflict;

import datatransfer.model.*;
import datatransfer.codec.EncodedValue;
import datatransfer.decision.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer kararlarının değişmiş ön görüntü, hedef veya karar sürümüyle sessizce yeniden kullanılmasını sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class DecisionBindingTest {
    private final TableId table=new TableId("OWNER","RECORDS");
    private final SourceRowId source=new SourceRowId(new SourceDatabaseIdentity("SRC","SRC","PDB"),table,key("1"));
    private final TargetRowId target=new TargetRowId(table,key("9"));
    @Test void changedPreimageInvalidatesDecisionsEvenWhenSchemaAndScnAreIdentical()throws Exception {
        var original=preview("before",123,Set.of());var decisions=DecisionSet.bind(original,1,List.of(reuse()));
        assertTrue(new DecisionBindings().check(original,decisions).valid());
        assertCode("PREVIEW_CHANGED",new DecisionBindings().check(preview("after",123,Set.of()),decisions));
    }
    @Test void newSnapshotOrChangedTriggerApprovalInvalidatesExistingDecisions()throws Exception {
        var decisions=DecisionSet.bind(preview("before",123,Set.of()),1,List.of(reuse()));
        assertCode("PREVIEW_CHANGED",new DecisionBindings().check(preview("before",124,Set.of()),decisions));
        assertCode("PREVIEW_CHANGED",new DecisionBindings().check(preview("before",123,Set.of("a".repeat(64))),decisions));
    }
    @Test void wrongTargetIdentityIsRejected()throws Exception {
        var preview=preview("before",123,Set.of());var valid=DecisionSet.bind(preview,1,List.of(reuse()));
        var wrong=new TargetIdentity("OTHER","OTHER","PDB","SERVICE","USER","OWNER",19,"19","driver");
        var changed=new DecisionSet(1,1,valid.packageHash(),valid.profileHash(),valid.previewHash(),wrong,valid.rows());
        assertCode("TARGET_CHANGED",new DecisionBindings().check(preview,changed));
    }
    @Test void changedDecisionOrRevisionChangesItsDigestWithoutMutatingOldChoices()throws Exception {
        var preview=preview("before",123,Set.of());var input=new ArrayList<RowDecision>();input.add(reuse());
        var original=DecisionSet.bind(preview,1,input);String originalHash=new DecisionHashes().hash(original);
        input.clear();assertEquals(1,original.rows().size());
        var exclude=new RowDecision(source,DecisionAction.SKIP_EXCLUDE,null,Set.of(),Set.of());
        assertNotEquals(originalHash,new DecisionHashes().hash(DecisionSet.bind(preview,1,List.of(exclude))));
        assertNotEquals(originalHash,new DecisionHashes().hash(DecisionSet.bind(preview,2,List.of(reuse()))));
        assertEquals(originalHash,new DecisionHashes().hash(original));
    }
    @Test void duplicateSourceDecisionsAndUnsupportedVersionsAreRejected()throws Exception {
        var preview=preview("before",123,Set.of());var valid=DecisionSet.bind(preview,1,List.of(reuse()));
        assertThrows(IllegalArgumentException.class,()->DecisionSet.bind(preview,1,List.of(reuse(),reuse())));
        assertThrows(IllegalArgumentException.class,()->new DecisionSet(2,1,valid.packageHash(),valid.profileHash(),valid.previewHash(),valid.target(),valid.rows()));
        assertThrows(IllegalArgumentException.class,()->DecisionSet.bind(preview,0,List.of(reuse())));
        assertFalse(valid.toString().contains("before"));assertFalse(valid.toString().contains("key="));
    }
    @Test void changedReferenceInventoryInvalidatesPreviousDecisions()throws Exception {
        var original=preview("before",123,Set.of());var choices=DecisionSet.bind(original,1,List.of(reuse()));
        var reference=new ForeignKeyMetadata(new TableId("OTHER","CHILD"),"FK",List.of("PARENT_ID"),table,List.of("ID"),true,true,false,"NO ACTION");
        var changed=new Preview(original.packageHash(),original.profileHash(),original.metadataHash(),original.target(),original.targetScn(),original.rows(),original.approvedTriggerHashes(),new ReferenceCatalog(true,Map.of(table,List.of(reference))));
        assertCode("PREVIEW_CHANGED",new DecisionBindings().check(changed,choices));
    }
    private Preview preview(String note,long scn,Set<String> approvals) {
        var identity=new TargetIdentity("DST","DST","PDB","SERVICE","USER","OWNER",19,"19","driver");
        var metadata=new MetadataSnapshot(identity,MetadataSide.TARGET,Map.of(),Map.of(),List.of(),Instant.EPOCH);
        var candidate=new MatchCandidate(target,new MatchRule(MatchRule.Kind.BUSINESS_KEY,"OWNER","PK_RECORD",List.of("ID")),Map.of("ID",new EncodedValue(OracleType.NUMBER,"9",null),"NOTE",new EncodedValue(OracleType.VARCHAR2,note,null)));
        var match=new MatchResolution(source,MatchResolution.Status.VERIFIED,MatchResolution.Reason.BUSINESS_MATCH,List.of(candidate));
        return new Preview("1".repeat(64),"2".repeat(64),"3".repeat(64),metadata,scn,Map.of(source,new RowPreview(match,List.of())),approvals,new ReferenceCatalog(true,Map.of(table,List.of())));
    }
    private RowDecision reuse(){return new RowDecision(source,DecisionAction.SKIP_REUSE,target,Set.of(),Set.of());}
    private KeyTuple key(String value){return new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,value)));}
    private void assertCode(String code,datatransfer.profile.ValidationResult result){assertTrue(result.issues().stream().anyMatch(i->i.code().equals(code)),()->"Missing issue "+code);}
}
