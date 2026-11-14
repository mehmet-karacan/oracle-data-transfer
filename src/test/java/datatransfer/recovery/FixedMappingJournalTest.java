package datatransfer.recovery;

import datatransfer.archive.ArchiveTestKeys;
import datatransfer.codec.EncodedValue;
import datatransfer.conflict.TargetRowId;
import datatransfer.decision.*;
import datatransfer.mapping.*;
import datatransfer.model.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer yazımdan önce sabitlenen bileşik eşlemelerini gerçek şifreli günlükte sınar.
 * Tahsisi yazılmış sonuç gibi göstermemeli ve sonuç kaydının sabit hedefi değiştirmesine izin vermemelidir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FixedMappingJournalTest {
    @TempDir Path directory;
    private ArchiveTestKeys keys;
    @BeforeAll void setup()throws Exception {keys=new ArchiveTestKeys();}
    @Test void recoversFixedCompositeKeyWithoutClaimingAWrite()throws Exception {
        var decision=decision(1);var binding=RunEventCodecTest.binding(List.of(decision));var mapping=mapping(binding,decision,100,MappingState.ALLOCATED);
        try(var journal=applying("fixed",binding,List.of(decision))) {
            journal.appendDurable(allocation(decision,100));journal.appendDurable(new RunEvent.FixedMapping(mapping));
        }
        var run=new RunRecovery().load(directory.resolve("fixed.odtj"),keys);
        assertEquals(RunState.APPLYING,run.state());assertEquals(mapping,run.fixedMappings().get(decision.source()));
        assertTrue(run.mappings().isEmpty());assertTrue(run.afterImages().isEmpty());
        assertThrows(UnsupportedOperationException.class,()->run.fixedMappings().clear());
    }
    @Test void retainsGeneratedAuditSeparatelyFromFixedReferenceKeys()throws Exception {
        var decision=decision(1);var binding=RunEventCodecTest.binding(List.of(decision));var fixed=mapping(binding,decision,100,MappingState.ALLOCATED);
        try(var journal=applying("audit",binding,List.of(decision))) {
            journal.appendDurable(allocation(decision,100));journal.appendDurable(new RunEvent.FixedMapping(fixed));
            var actual=new HashMap<>(fixed.referenceValues());actual.put("AUDIT",number(7));
            journal.appendDurable(new RunEvent.RowResult(mapping(binding,decision,100,MappingState.WRITTEN),actual));
            journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));
        }
        var run=new RunRecovery().load(directory.resolve("audit.odtj"),keys);assertEquals(RunState.COMMIT_UNKNOWN,run.state());
        assertEquals(MappingState.ALLOCATED,run.fixedMappings().get(decision.source()).state());assertEquals(MappingState.WRITTEN,run.mappings().get(decision.source()).state());
    }
    @Test void refusesResultBeforeEveryActiveMappingIsDurable()throws Exception {
        var first=decision(1);var second=decision(2);var decisions=List.of(first,second);var binding=RunEventCodecTest.binding(decisions);
        try(var journal=applying("partial",binding,decisions)) {
            journal.appendDurable(allocation(first,100));journal.appendDurable(allocation(second,101));journal.appendDurable(new RunEvent.FixedMapping(mapping(binding,first,100,MappingState.ALLOCATED)));
            var values=new HashMap<>(mapping(binding,first,100,MappingState.WRITTEN).referenceValues());values.put("AUDIT",number(7));
            assertThrows(IOException.class,()->journal.appendDurable(new RunEvent.RowResult(mapping(binding,first,100,MappingState.WRITTEN),values)));
        }
    }
    @Test void permitsActualCharacterPaddingAndNullableReferences()throws Exception {
        var decision=decision(1);var binding=RunEventCodecTest.binding(List.of(decision));var base=mapping(binding,decision,100,MappingState.ALLOCATED);
        var refs=new HashMap<>(base.referenceValues());refs.put("TAG",new EncodedValue(OracleType.NCHAR,"A",null));refs.put("OPTIONAL",new EncodedValue(OracleType.NUMBER,null,null));
        var fixed=new KeyMapping(binding.packageId(),base.source(),base.target(),base.action(),MappingState.ALLOCATED,refs);
        try(var journal=applying("padded",binding,List.of(decision))) {
            journal.appendDurable(allocation(decision,100));journal.appendDurable(new RunEvent.FixedMapping(fixed));
            var actual=new HashMap<>(refs);actual.put("TAG",new EncodedValue(OracleType.NCHAR,"A   ",null));
            var written=new KeyMapping(binding.packageId(),base.source(),base.target(),base.action(),MappingState.WRITTEN,actual);actual.put("AUDIT",number(7));
            journal.appendDurable(new RunEvent.RowResult(written,actual));journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));
        }
        assertEquals(RunState.COMMIT_UNKNOWN,new RunRecovery().load(directory.resolve("padded.odtj"),keys).state());
    }
    @Test void refusesDuplicateAndMismatchedFixedMapping()throws Exception {
        for(String mutation:List.of("duplicate","allocation","pending","written","package")) {
            var decision=decision(1);var binding=RunEventCodecTest.binding(List.of(decision));var fixed=mapping(binding,decision,100,MappingState.ALLOCATED);
            try(var journal=applying(mutation,binding,List.of(decision))) {
                journal.appendDurable(allocation(decision,100));
                if(mutation.equals("duplicate"))journal.appendDurable(new RunEvent.FixedMapping(fixed));
                var references=new HashMap<>(fixed.referenceValues());if(mutation.equals("pending"))references.put("AUDIT",number(9));
                var candidate=mutation.equals("allocation")?mapping(binding,decision,101,MappingState.ALLOCATED):new KeyMapping(mutation.equals("package")?UUID.randomUUID():binding.packageId(),fixed.source(),fixed.target(),fixed.action(),mutation.equals("written")?MappingState.WRITTEN:MappingState.ALLOCATED,references);
                assertThrows(IOException.class,()->journal.appendDurable(new RunEvent.FixedMapping(candidate)));
            }
        }
    }
    @Test void refusesResultThatChangesDerivedReferenceWithoutChangingAllocatedPart()throws Exception {
        var decision=decision(1);var binding=RunEventCodecTest.binding(List.of(decision));var fixed=mapping(binding,decision,100,MappingState.ALLOCATED);
        try(var journal=applying("changed-derived",binding,List.of(decision))) {
            journal.appendDurable(allocation(decision,100));journal.appendDurable(new RunEvent.FixedMapping(fixed));
            var values=new HashMap<>(fixed.referenceValues());values.put("LINE_NO",number(2));values.put("AUDIT",number(7));
            var target=new TargetRowId(fixed.target().table(),new KeyTuple(List.of("P_ID","LINE_NO"),List.of(new OracleValue(OracleType.NUMBER,"100"),new OracleValue(OracleType.NUMBER,"2"))));
            var result=new KeyMapping(binding.packageId(),decision.source(),target,decision.action(),MappingState.WRITTEN,Map.of("P_ID",number(100),"LINE_NO",number(2)));
            assertThrows(IOException.class,()->journal.appendDurable(new RunEvent.RowResult(result,values)));
        }
    }
    private EncryptedRunJournal applying(String name,RunBinding binding,List<RowDecision> decisions)throws Exception {
        var journal=EncryptedRunJournal.create(directory.resolve(name+".odtj"),binding,keys.recipient("recipient"),keys.signing("sender"));
        try {journal.appendDurable(new RunEvent.Decisions(decisions));journal.appendDurable(new RunEvent.State(RunState.DECIDED));journal.appendDurable(new RunEvent.State(RunState.APPLYING));return journal;}
        catch(Exception failure){journal.close();throw failure;}
    }
    private RowDecision decision(int value) {
        var base=RunEventCodecTest.source();var source=new SourceRowId(base.source(),base.table(),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,Integer.toString(value)))));
        return new RowDecision(source,DecisionAction.INSERT_NEW,null,Set.of(),Set.of());
    }
    private RunEvent.Allocation allocation(RowDecision decision,int parent){return new RunEvent.Allocation(new AllocationResult(decision.source(),Map.of("P_ID",number(parent)),Set.of("AUDIT")));}
    private KeyMapping mapping(RunBinding binding,RowDecision decision,int parent,MappingState state) {
        var target=new TargetRowId(new TableId("T","ITEMS"),new KeyTuple(List.of("P_ID","LINE_NO"),List.of(new OracleValue(OracleType.NUMBER,Integer.toString(parent)),new OracleValue(OracleType.NUMBER,"1"))));
        return new KeyMapping(binding.packageId(),decision.source(),target,decision.action(),state,Map.of("P_ID",number(parent),"LINE_NO",number(1)));
    }
    private EncodedValue number(int value){return new EncodedValue(OracleType.NUMBER,Integer.toString(value),null);}
}
