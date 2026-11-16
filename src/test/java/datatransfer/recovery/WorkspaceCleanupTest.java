package datatransfer.recovery;

import datatransfer.archive.ArchiveTestKeys;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer temizliğini gerçek özel klasörler ve imzalı şifreli test günlükleriyle sınar.
 * Veritabanı kullanılmaz. Yalnız bu testin oluşturduğu geçici çalışma dosyaları silinir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkspaceCleanupTest {
    @TempDir Path directory;
    private ArchiveTestKeys keys;
    @BeforeAll void keys()throws Exception {keys=new ArchiveTestKeys();}
    @Test void previewsAndDeletesOnlyConfirmedTerminalRunsWhileRetainingClaimsAndKeys()throws Exception {
        var workspace=OperatorWorkspace.openOrCreate(directory.resolve("workspace"));
        UUID committed=write(workspace,RunState.COMMITTED),rolledBack=write(workspace,RunState.ROLLED_BACK),pending=write(workspace,RunState.PREVIEWED);
        Path claim=workspace.claims().resolve("retained.claim"),key=directory.resolve("keys.p12");Files.writeString(claim,"keep-claim");Files.writeString(key,"keep-key");
        var cleanup=new WorkspaceCleanup(workspace,keys);var plan=cleanup.plan(List.of(committed,rolledBack));
        assertEquals(2,plan.runs().size());assertTrue(plan.hash().matches("[0-9a-f]{64}"));assertEquals(plan.hash(),cleanup.plan(List.of(rolledBack,committed)).hash());
        assertTrue(Files.exists(workspace.runs().resolve(committed.toString()).resolve("journal.odtj")));
        assertThrows(IOException.class,()->cleanup.execute(plan,"0".repeat(64)));assertTrue(Files.exists(workspace.runs().resolve(committed.toString())));
        var result=cleanup.execute(plan,plan.hash());assertTrue(result.complete());assertEquals(Set.of(committed,rolledBack),Set.copyOf(result.removedRuns()));assertNull(result.interruptedRun());
        assertFalse(Files.exists(workspace.runs().resolve(committed.toString())));assertFalse(Files.exists(workspace.runs().resolve(rolledBack.toString())));
        assertTrue(Files.exists(workspace.runs().resolve(pending.toString()).resolve("journal.odtj")));assertEquals("keep-claim",Files.readString(claim));assertEquals("keep-key",Files.readString(key));workspace.requireSafe();
    }
    @Test void refusesUnresolvedDamagedOrLiveJournalsWithoutDeletingAnySelectedRun()throws Exception {
        var workspace=OperatorWorkspace.openOrCreate(directory.resolve("workspace"));UUID terminal=write(workspace,RunState.COMMITTED);var cleanup=new WorkspaceCleanup(workspace,keys);
        for(var state:List.of(RunState.PREVIEWED,RunState.DECIDED,RunState.APPLYING,RunState.READY_TO_COMMIT,RunState.COMMIT_UNKNOWN)) {
            UUID pending=write(workspace,state);assertThrows(IOException.class,()->cleanup.plan(List.of(terminal,pending)));assertTrue(Files.exists(workspace.runs().resolve(terminal.toString())));
        }
        Path journal=workspace.runs().resolve(terminal.toString()).resolve("journal.odtj");
        try(var channel=FileChannel.open(journal,StandardOpenOption.READ,StandardOpenOption.WRITE);var lock=channel.lock()){assertThrows(IOException.class,()->cleanup.plan(List.of(terminal)));}
        byte[] bytes=Files.readAllBytes(journal);bytes[bytes.length-20]^=1;Files.write(journal,bytes);assertThrows(IOException.class,()->cleanup.plan(List.of(terminal)));assertArrayEquals(bytes,Files.readAllBytes(journal));
    }
    @Test void revalidatesWholeSelectionAndRefusesExtraFilesOrChangedJournals()throws Exception {
        var workspace=OperatorWorkspace.openOrCreate(directory.resolve("workspace"));UUID first=write(workspace,RunState.COMMITTED),second=write(workspace,RunState.ROLLED_BACK);var cleanup=new WorkspaceCleanup(workspace,keys);
        var plan=cleanup.plan(List.of(first,second));Path extra=workspace.runs().resolve(second.toString()).resolve("private-key.p12");Files.writeString(extra,"never-delete");
        assertThrows(IOException.class,()->cleanup.execute(plan,plan.hash()));assertTrue(Files.exists(workspace.runs().resolve(first.toString()).resolve("journal.odtj")));assertEquals("never-delete",Files.readString(extra));
        Files.delete(extra);var expected=cleanup.plan(List.of(first,second));
        Path journal=workspace.runs().resolve(second.toString()).resolve("journal.odtj");var time=Files.getLastModifiedTime(journal);byte[] bytes=Files.readAllBytes(journal);bytes[bytes.length/2]^=1;Files.write(journal,bytes);Files.setLastModifiedTime(journal,time);
        assertThrows(IOException.class,()->cleanup.execute(expected,expected.hash()));assertTrue(Files.exists(workspace.runs().resolve(first.toString()).resolve("journal.odtj")));
    }
    @Test void rejectsDuplicateMissingAndUnboundedSelections()throws Exception {
        var workspace=OperatorWorkspace.openOrCreate(directory.resolve("workspace"));UUID id=write(workspace,RunState.COMMITTED);var cleanup=new WorkspaceCleanup(workspace,keys);
        assertThrows(IOException.class,()->cleanup.plan(List.of()));assertThrows(IOException.class,()->cleanup.plan(List.of(id,id)));assertThrows(IOException.class,()->cleanup.plan(List.of(UUID.randomUUID())));
        assertThrows(IOException.class,()->cleanup.plan(java.util.stream.IntStream.range(0,101).mapToObj(i->UUID.randomUUID()).toList()));assertTrue(Files.exists(workspace.runs().resolve(id.toString())));
        assertThrows(IOException.class,()->cleanup.plan(Arrays.asList(id,null)));
        var other=workspace.createRun(UUID.randomUUID());Files.copy(workspace.runs().resolve(id.toString()).resolve("journal.odtj"),other.journal());
        assertThrows(IOException.class,()->cleanup.plan(List.of(UUID.fromString(other.directory().getFileName().toString()))));assertTrue(Files.exists(other.journal()));
    }
    @Test void rejectsRunJunctionAfterPlanAndLeavesMovedJournalUntouched()throws Exception {
        var workspace=OperatorWorkspace.openOrCreate(directory.resolve("workspace"));UUID id=write(workspace,RunState.COMMITTED);var cleanup=new WorkspaceCleanup(workspace,keys);var plan=cleanup.plan(List.of(id));
        Path run=workspace.runs().resolve(id.toString()),moved=directory.resolve("moved");
        assertTrue(run.toAbsolutePath().normalize().startsWith(directory.toAbsolutePath().normalize()));assertTrue(moved.toAbsolutePath().normalize().startsWith(directory.toAbsolutePath().normalize()));Files.move(run,moved);
        if(System.getProperty("os.name").startsWith("Windows")) {
            var process=new ProcessBuilder("cmd.exe","/c","mklink","/J",run.toString(),moved.toString()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if(!process.waitFor(10,java.util.concurrent.TimeUnit.SECONDS)){process.destroyForcibly();fail("Junction hazırlığı süresi aşıldı.");}assertEquals(0,process.exitValue());
        }else Files.createSymbolicLink(run,moved);
        try{assertThrows(IOException.class,()->cleanup.execute(plan,plan.hash()));assertTrue(Files.exists(moved.resolve("journal.odtj")));}finally{Files.delete(run);}
    }
    private UUID write(OperatorWorkspace workspace,RunState state)throws Exception {
        var binding=RunEventCodecTest.binding(List.of());var run=workspace.createRun(binding.runId());
        try(var journal=EncryptedRunJournal.create(run.journal(),binding,keys.recipient("recipient"),keys.signing("sender"))) {
            if(state==RunState.PREVIEWED)return binding.runId();
            if(state==RunState.ROLLED_BACK){journal.appendDurable(new RunEvent.State(state));return binding.runId();}
            journal.appendDurable(new RunEvent.State(RunState.DECIDED));if(state==RunState.DECIDED)return binding.runId();
            journal.appendDurable(new RunEvent.State(RunState.APPLYING));if(state==RunState.APPLYING)return binding.runId();
            journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));if(state!=RunState.READY_TO_COMMIT)journal.appendDurable(new RunEvent.State(state));
        }
        return binding.runId();
    }
}
