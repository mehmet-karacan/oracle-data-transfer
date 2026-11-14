package datatransfer.conflict;

import datatransfer.model.*;
import datatransfer.codec.EncodedValue;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer eşleşmelerinde PK çakışmasının iş kimliği sayılmasını ve örtük kayıt birleştirmeyi sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class MatchResolverTest {
    private final MatchResolver resolver=new MatchResolver();
    private final TableId target=new TableId("TEST","TARGET");
    @Test void noCandidateAllowsAnUnmatchedResolution() {
        assertEquals(MatchResolution.Status.NONE,resolver.resolve(source("1"),List.of()).status());
    }
    @Test void samePkDifferentBusinessRecordIsNotReusable() {
        var result=resolver.resolve(source("1"),List.of(candidate("1",MatchRule.Kind.PRIMARY_KEY,"ID","other-business")));
        assertEquals(MatchResolution.Status.UNVERIFIED,result.status());
        assertEquals(MatchResolution.Reason.NO_BUSINESS_MATCH,result.reason());
    }
    @Test void aUniqueCollisionDoesNotProveBusinessIdentity() {
        assertEquals(MatchResolution.Status.UNVERIFIED,resolver.resolve(source("1"),List.of(candidate("9",MatchRule.Kind.UNIQUE_CONSTRAINT,"CODE","business"))).status());
    }
    @Test void businessAndOtherRulesMayIdentifyTheSameTarget() {
        var result=resolver.resolve(source("1"),List.of(candidate("9",MatchRule.Kind.BUSINESS_KEY,"CODE","business"),candidate("9",MatchRule.Kind.UNIQUE_CONSTRAINT,"CODE","business")));
        assertEquals(MatchResolution.Status.VERIFIED,result.status());
        assertEquals(key("9"),result.candidates().getFirst().target().key());
        assertEquals(2,result.candidates().size());
    }
    @Test void uniqueKeysPointingToDifferentRowsAreAmbiguousEvenWithBusinessMatch() {
        var result=resolver.resolve(source("1"),List.of(candidate("1",MatchRule.Kind.PRIMARY_KEY,"ID","other"),candidate("9",MatchRule.Kind.BUSINESS_KEY,"CODE","business")));
        assertEquals(MatchResolution.Status.AMBIGUOUS,result.status());
        assertEquals(MatchResolution.Reason.DIFFERENT_TARGETS,result.reason());
    }
    @Test void twoSourceRowsCannotMergeImplicitly() {
        var result=resolver.resolveAll(Map.of(source("1"),List.of(candidate("9",MatchRule.Kind.BUSINESS_KEY,"CODE","business")),
            source("2"),List.of(candidate("9",MatchRule.Kind.BUSINESS_KEY,"CODE","business")),source("3"),List.of()));
        for(String id:List.of("1","2")) {
            assertEquals(MatchResolution.Status.AMBIGUOUS,result.get(source(id)).status());
            assertEquals(MatchResolution.Reason.SHARED_TARGET,result.get(source(id)).reason());
        }
        assertEquals(MatchResolution.Status.NONE,result.get(source("3")).status());
    }
    @Test void inconsistentPreimagesCannotBecomeAnApprovedMatch() {
        assertThrows(IllegalArgumentException.class,()->resolver.resolve(source("1"),List.of(candidate("9",MatchRule.Kind.BUSINESS_KEY,"CODE","before"),candidate("9",MatchRule.Kind.UNIQUE_CONSTRAINT,"CODE","after"))));
    }
    @Test void routineDiagnosticsDoNotExposeRecordValues() {
        var result=resolver.resolve(source("123456789"),List.of(candidate("987654321",MatchRule.Kind.BUSINESS_KEY,"CODE","private-business-value")));
        for(String output:List.of(result.toString(),result.candidates().getFirst().toString(),result.candidates().getFirst().target().toString())) {
            assertFalse(output.contains("123456789"));assertFalse(output.contains("987654321"));assertFalse(output.contains("private-business-value"));
        }
    }
    private MatchCandidate candidate(String id,MatchRule.Kind kind,String column,String code) {
        return new MatchCandidate(new TargetRowId(target,key(id)),new MatchRule(kind,"TEST","RULE_"+kind,List.of(column)),
            Map.of("ID",new EncodedValue(OracleType.NUMBER,id,null),"CODE",new EncodedValue(OracleType.VARCHAR2,code,null)));
    }
    private KeyTuple key(String id){return new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,id)));}
    private SourceRowId source(String id){return new SourceRowId(new SourceDatabaseIdentity("SRC","SRC","PDB"),new TableId("TEST","SOURCE"),key(id));}
}
