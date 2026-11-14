package datatransfer.recovery;

import datatransfer.archive.ArchiveTestKeys;
import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.decision.*;
import datatransfer.mapping.*;
import datatransfer.model.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer kurtarma okuyucusunu gerçek şifreli dosyalar ve kesilmiş işlem aşamalarıyla sınar.
 * Hedefe bağlanmaz. Kalıcı aşamanın commit kanıtı olarak yanlış yorumlanmasını ve bozuk olayların kabulünü engeller.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RunRecoveryTest {
    @TempDir Path directory;
    private ArchiveTestKeys keys;
    @BeforeAll void keys()throws Exception {keys=new ArchiveTestKeys();}
    @Test void readyWithoutTerminalBecomesUnknownAndRetainsMappingAndImages()throws Exception {
        var path=write("ready",RunState.READY_TO_COMMIT);var run=new RunRecovery().load(path,keys);
        assertEquals(RunState.READY_TO_COMMIT,run.recordedState());assertEquals(RunState.COMMIT_UNKNOWN,run.state());
        assertEquals(1,run.decisions().size());assertEquals(1,run.allocations().size());assertEquals(1,run.mappings().size());
        assertEquals("1",run.mappings().get(source()).target().key().values().getFirst().value());
        assertTrue(run.beforeImages().get(source()).matches(values("confidential-before")));
        assertTrue(run.afterImages().get(source()).matches(values("confidential-after")));
        assertFalse(run.afterImages().get(source()).matches(values("confidential-before")));
        assertFalse(run.toString().contains("confidential"));assertFalse(run.beforeImages().toString().contains("confidential"));
        assertThrows(UnsupportedOperationException.class,()->run.mappings().clear());
    }
    @Test void applyingIsNotAssumedRolledBackAndTerminalStatesStayDistinct()throws Exception {
        for(var state:List.of(RunState.PREVIEWED,RunState.DECIDED,RunState.APPLYING,RunState.ROLLED_BACK,RunState.COMMITTED,RunState.COMMIT_UNKNOWN)) {
            var run=new RunRecovery().load(write(state.name(),state),keys);assertEquals(state,run.recordedState());assertEquals(state,run.state());
        }
    }
    @Test void rejectsIncompleteFinalFrameInsteadOfReturningEarlierValidState()throws Exception {
        var path=write("torn",RunState.COMMITTED);var bytes=Files.readAllBytes(path);Files.write(path,Arrays.copyOf(bytes,bytes.length-1));
        assertThrows(IOException.class,()->new RunRecovery().load(path,keys));
    }
    @Test void authenticButInvalidEventSequenceAndHeaderIdentityAreRejected()throws Exception {
        var binding=binding();var codec=new RunEventCodec();
        for(String mutation:List.of("no-header","different-id","second-header","early-commit")) {
            var path=directory.resolve(mutation+".odtj");
            try(var file=JournalFrameFile.create(path,mutation.equals("different-id")?UUID.randomUUID():binding.runId(),keys.recipient("recipient"),keys.signing("sender"))) {
                if(!mutation.equals("no-header"))file.appendDurable(codec.encode(new RunEvent.Header(binding)));
                if(mutation.equals("second-header"))file.appendDurable(codec.encode(new RunEvent.Header(binding)));
                else file.appendDurable(codec.encode(new RunEvent.State(RunState.COMMITTED)));
            }
            assertThrows(IOException.class,()->new RunRecovery().load(path,keys),mutation);
        }
        var empty=directory.resolve("empty.odtj");try(var file=JournalFrameFile.create(empty,binding.runId(),keys.recipient("recipient"),keys.signing("sender"))){}
        assertThrows(IOException.class,()->new RunRecovery().load(empty,keys));
    }
    @Test void liveWriterIsNotARecoverableSnapshot()throws Exception {
        var path=directory.resolve("live.odtj");try(var journal=EncryptedRunJournal.create(path,binding(),keys.recipient("recipient"),keys.signing("sender"))) {
            assertThrows(IOException.class,()->new RunRecovery().load(path,keys));
        }
        assertEquals(RunState.PREVIEWED,new RunRecovery().load(path,keys).state());
    }
    @Test void removingWholeTerminalFrameIsConservativelyUnknown()throws Exception {
        var path=write("removed-terminal",RunState.COMMITTED);byte[] bytes=Files.readAllBytes(path);int position=24,last=24;
        while(position<bytes.length){last=position;position+=4+ByteBuffer.wrap(bytes,position,4).getInt();}
        Files.write(path,Arrays.copyOf(bytes,last));assertEquals(RunState.COMMIT_UNKNOWN,new RunRecovery().load(path,keys).state());
    }
    private Path write(String name,RunState finalState)throws Exception {
        var path=directory.resolve(name+".odtj");var binding=binding();
        try(var journal=EncryptedRunJournal.create(path,binding,keys.recipient("recipient"),keys.signing("sender"))) {
            if(finalState==RunState.PREVIEWED)return path;
            journal.appendDurable(new RunEvent.Decisions(List.of(decision())));journal.appendDurable(new RunEvent.State(RunState.DECIDED));
            if(finalState==RunState.DECIDED)return path;
            journal.appendDurable(new RunEvent.State(RunState.APPLYING));if(finalState==RunState.APPLYING)return path;
            if(finalState==RunState.ROLLED_BACK){journal.appendDurable(new RunEvent.State(finalState));return path;}
            journal.appendDurable(new RunEvent.BeforeImage(source(),target(),values("confidential-before")));
            journal.appendDurable(new RunEvent.Allocation(new AllocationResult(source(),Map.of("ID",values("").get("ID")),Set.of())));
            journal.appendDurable(new RunEvent.RowResult(new KeyMapping(binding.packageId(),source(),target(),DecisionAction.UPDATE,MappingState.WRITTEN,Map.of("ID",values("").get("ID"))),values("confidential-after")));
            journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));if(finalState!=RunState.READY_TO_COMMIT)journal.appendDurable(new RunEvent.State(finalState));
        }
        return path;
    }
    private SourceRowId source(){return RunEventCodecTest.source();}
    private TargetRowId target(){return new TargetRowId(new TableId("T","ITEMS"),source().key());}
    private RowDecision decision(){return new RowDecision(source(),DecisionAction.UPDATE,target(),Set.of("NOTE"),Set.of());}
    private RunBinding binding()throws Exception{return RunEventCodecTest.binding(List.of(decision()));}
    private Map<String,EncodedValue> values(String text){return Map.of("ID",new EncodedValue(OracleType.NUMBER,"1",null),"NOTE",new EncodedValue(OracleType.VARCHAR2,text,null));}
}
