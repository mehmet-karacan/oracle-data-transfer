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
 * Oracle Data Transfer günlük geçişlerini gerçek şifreli dosyada eksik karar, eşleme ve sonuç kayıtlarıyla sınar.
 * Veritabanı commit kanıtı üretmez. Yürütücünün bildirebileceği olay sırasını doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EncryptedRunJournalTest {
    @TempDir Path directory;
    private ArchiveTestKeys keys;
    @BeforeAll void keys()throws Exception {keys=new ArchiveTestKeys();}
    @Test void persistsBoundDecisionsAndImagesBeforeACompletedState()throws Exception {
        var decision=update();var binding=RunEventCodecTest.binding(List.of(decision));var path=directory.resolve("complete.odtj");
        try(var journal=create(path,binding)) {
            assertEquals(RunState.PREVIEWED,journal.state());journal.appendDurable(new RunEvent.Decisions(List.of(decision)));
            journal.appendDurable(new RunEvent.State(RunState.DECIDED));journal.appendDurable(new RunEvent.State(RunState.APPLYING));
            journal.appendDurable(allocation(decision));journal.appendDurable(new RunEvent.BeforeImage(decision.source(),decision.target(),values("before")));
            journal.appendDurable(result(binding,decision,values("after")));journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));
            assertEquals(RunState.READY_TO_COMMIT,journal.state());journal.appendDurable(new RunEvent.State(RunState.COMMITTED));assertEquals(RunState.COMMITTED,journal.state());
        }
        var events=new ArrayList<RunEvent>();var codec=new RunEventCodec();
        var scan=JournalFrameFile.scan(path,keys,(context,bytes)->events.add(codec.decode(bytes)));
        assertEquals(binding.runId(),scan.runId());assertEquals(9,scan.frameCount());assertEquals(new RunEvent.Header(binding),events.getFirst());
        assertEquals(new RunEvent.State(RunState.COMMITTED),events.getLast());assertEquals("before",((RunEvent.BeforeImage)events.get(5)).values().get("NOTE").value());
    }
    @Test void cannotDecideWithMissingDuplicatedOrDifferentDecisions()throws Exception {
        var expected=update();var binding=RunEventCodecTest.binding(List.of(expected));
        try(var journal=create(directory.resolve("missing.odtj"),binding)){assertThrows(IOException.class,()->journal.appendDurable(new RunEvent.State(RunState.DECIDED)));assertEquals(RunState.PREVIEWED,journal.state());}
        try(var journal=create(directory.resolve("duplicate.odtj"),binding)){journal.appendDurable(new RunEvent.Decisions(List.of(expected)));assertThrows(IOException.class,()->journal.appendDurable(new RunEvent.Decisions(List.of(expected))));}
        try(var journal=create(directory.resolve("different.odtj"),binding)){
            journal.appendDurable(new RunEvent.Decisions(List.of(new RowDecision(expected.source(),DecisionAction.SKIP_EXCLUDE,null,Set.of(),Set.of()))));
            assertThrows(IOException.class,()->journal.appendDurable(new RunEvent.State(RunState.DECIDED)));
        }
    }
    @Test void cannotCommitOrBecomeReadyWithoutAllActualResults()throws Exception {
        var decision=update();var binding=RunEventCodecTest.binding(List.of(decision));
        for(var forbidden:List.of(RunState.READY_TO_COMMIT,RunState.COMMITTED))try(var journal=applying("missing-"+forbidden,binding,decision)) {
            journal.appendDurable(allocation(decision));assertThrows(IOException.class,()->journal.appendDurable(new RunEvent.State(forbidden)));assertEquals(RunState.APPLYING,journal.state());
        }
    }
    @Test void resultRequiresAllocationAndExistingTargetPreimage()throws Exception {
        var decision=update();var binding=RunEventCodecTest.binding(List.of(decision));
        try(var journal=applying("no-allocation",binding,decision)){assertThrows(IOException.class,()->journal.appendDurable(result(binding,decision,values("after"))));}
        try(var journal=applying("no-preimage",binding,decision)){journal.appendDurable(allocation(decision));assertThrows(IOException.class,()->journal.appendDurable(result(binding,decision,values("after"))));}
    }
    @Test void refusesWrongPackageTargetAndUnselectedChanges()throws Exception {
        var decision=update();var binding=RunEventCodecTest.binding(List.of(decision));
        for(String mutation:List.of("package","target","column"))try(var journal=applying(mutation,binding,decision)) {
            journal.appendDurable(allocation(decision));journal.appendDurable(new RunEvent.BeforeImage(decision.source(),decision.target(),values("before")));
            var value=result(binding,decision,values("after"));var mapping=value.mapping();var image=new HashMap<>(value.values());
            if(mutation.equals("package"))mapping=new KeyMapping(UUID.randomUUID(),mapping.source(),mapping.target(),mapping.action(),mapping.state(),mapping.referenceValues());
            if(mutation.equals("target"))mapping=new KeyMapping(mapping.packageId(),mapping.source(),new TargetRowId(new TableId("OTHER","ITEMS"),mapping.target().key()),mapping.action(),mapping.state(),mapping.referenceValues());
            if(mutation.equals("column"))image.put("KEEP",new EncodedValue(OracleType.VARCHAR2,"unauthorized",null));
            var wrong=new RunEvent.RowResult(mapping,image);assertThrows(IOException.class,()->journal.appendDurable(wrong));
        }
    }
    @Test void terminalAndFailedJournalsRejectFurtherEvents()throws Exception {
        var decision=update();var binding=RunEventCodecTest.binding(List.of(decision));
        try(var journal=applying("rollback",binding,decision)) {
            journal.appendDurable(new RunEvent.State(RunState.ROLLED_BACK));assertThrows(IOException.class,()->journal.appendDurable(allocation(decision)));assertEquals(RunState.ROLLED_BACK,journal.state());
        }
        try(var journal=applying("poisoned",binding,decision)) {
            assertThrows(IOException.class,()->journal.appendDurable(new RunEvent.State(RunState.COMMITTED)));
            assertThrows(IOException.class,()->journal.appendDurable(new RunEvent.State(RunState.ROLLED_BACK)));assertEquals(RunState.APPLYING,journal.state());
        }
    }
    @Test void reuseRequiresMatchingImageAndExcludeNeedsNoResult()throws Exception {
        var base=update();var reuse=new RowDecision(base.source(),DecisionAction.SKIP_REUSE,base.target(),Set.of(),Set.of());var binding=RunEventCodecTest.binding(List.of(reuse));
        try(var journal=applying("reuse",binding,reuse)) {
            journal.appendDurable(allocation(reuse));journal.appendDurable(new RunEvent.BeforeImage(reuse.source(),reuse.target(),values("before")));
            journal.appendDurable(result(binding,reuse,values("before")));journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));
            journal.appendDurable(new RunEvent.State(RunState.COMMIT_UNKNOWN));assertEquals(RunState.COMMIT_UNKNOWN,journal.state());
        }
        var exclude=new RowDecision(base.source(),DecisionAction.SKIP_EXCLUDE,null,Set.of(),Set.of());var excludedBinding=RunEventCodecTest.binding(List.of(exclude));
        try(var journal=applying("exclude",excludedBinding,exclude)){journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));assertEquals(RunState.READY_TO_COMMIT,journal.state());}
    }
    @Test void acceptsOnlyBoundAuditChangesAndPreservesTheirActualValues()throws Exception {
        var decision=update();var base=RunEventCodecTest.binding(List.of(decision));
        var binding=withGeneration(base,new UpdateGeneration(decision.source().table(),decision.target().table(),Set.of("KEEP")));
        var path=directory.resolve("audit.odtj");var after=new HashMap<>(values("after"));after.put("KEEP",new EncodedValue(OracleType.VARCHAR2,"generated-audit",null));
        try(var journal=applying("audit",binding,decision)) {
            journal.appendDurable(allocation(decision));journal.appendDurable(new RunEvent.BeforeImage(decision.source(),decision.target(),values("before")));
            journal.appendDurable(result(binding,decision,after));journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));
            assertEquals(RunState.READY_TO_COMMIT,journal.state());
        }
        var events=new ArrayList<RunEvent>();var codec=new RunEventCodec();JournalFrameFile.scan(path,keys,(context,bytes)->events.add(codec.decode(bytes)));
        assertEquals(binding,((RunEvent.Header)events.getFirst()).binding());
        assertEquals("generated-audit",events.stream().filter(RunEvent.RowResult.class::isInstance).map(RunEvent.RowResult.class::cast).findFirst().orElseThrow().values().get("KEEP").value());
    }
    @Test void auditPermissionCannotEscapeSourceTargetActionOrReferenceScope()throws Exception {
        for(String mutation:List.of("source","target","reuse","reference","selected")) {
            var original=update();var decision=mutation.equals("reuse")?new RowDecision(original.source(),DecisionAction.SKIP_REUSE,original.target(),Set.of(),Set.of()):original;
            var source=mutation.equals("source")?new TableId("OTHER","ITEMS"):decision.source().table();
            var target=mutation.equals("target")?new TableId("OTHER","ITEMS"):decision.target().table();
            String column=mutation.equals("reference")?"ID":mutation.equals("selected")?"NOTE":"KEEP";
            var binding=withGeneration(RunEventCodecTest.binding(List.of(decision)),new UpdateGeneration(source,target,Set.of(column)));
            try(var journal=applying("audit-"+mutation,binding,decision)) {
                journal.appendDurable(allocation(decision));journal.appendDurable(new RunEvent.BeforeImage(decision.source(),decision.target(),values("before")));
                var after=new HashMap<>(values(mutation.equals("reuse")?"before":"after"));
                if(!mutation.equals("reference")&&!mutation.equals("selected"))after.put("KEEP",new EncodedValue(OracleType.VARCHAR2,"unauthorized",null));
                assertThrows(IOException.class,()->journal.appendDurable(result(binding,decision,after)));
            }
        }
    }
    private RunBinding withGeneration(RunBinding b,UpdateGeneration policy){return new RunBinding(b.formatVersion(),b.runId(),b.packageId(),b.packageHash(),b.profileHash(),b.previewHash(),b.metadataHash(),b.decisionHash(),b.planHash(),b.target(),b.decisionRevision(),b.rowCount(),List.of(policy));}
    private EncryptedRunJournal create(Path path,RunBinding binding)throws Exception{return EncryptedRunJournal.create(path,binding,keys.recipient("recipient"),keys.signing("sender"));}
    private EncryptedRunJournal applying(String name,RunBinding binding,RowDecision decision)throws Exception {
        var journal=create(directory.resolve(name+".odtj"),binding);journal.appendDurable(new RunEvent.Decisions(List.of(decision)));
        journal.appendDurable(new RunEvent.State(RunState.DECIDED));journal.appendDurable(new RunEvent.State(RunState.APPLYING));return journal;
    }
    private RowDecision update(){var source=RunEventCodecTest.source();return new RowDecision(source,DecisionAction.UPDATE,new TargetRowId(new TableId("T","ITEMS"),source.key()),Set.of("NOTE"),Set.of());}
    private Map<String,EncodedValue> values(String note){return Map.of("ID",new EncodedValue(OracleType.NUMBER,"1",null),"NOTE",new EncodedValue(OracleType.VARCHAR2,note,null),"KEEP",new EncodedValue(OracleType.VARCHAR2,"same",null));}
    private RunEvent.Allocation allocation(RowDecision decision){return new RunEvent.Allocation(new AllocationResult(decision.source(),Map.of("ID",values("").get("ID")),Set.of()));}
    private RunEvent.RowResult result(RunBinding binding,RowDecision decision,Map<String,EncodedValue> values) {
        return new RunEvent.RowResult(new KeyMapping(binding.packageId(),decision.source(),decision.target(),decision.action(),decision.action()==DecisionAction.SKIP_REUSE?MappingState.REUSED:MappingState.WRITTEN,Map.of("ID",values.get("ID"))),values);
    }
}
