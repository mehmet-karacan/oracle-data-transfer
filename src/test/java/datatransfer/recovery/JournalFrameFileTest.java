package datatransfer.recovery;

import datatransfer.archive.ArchiveTestKeys;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer şifreli günlük dosyasını gerçek yerel dosya kilidi ve bozulmuş çerçevelerle sınar.
 * Bu testler olay durum makinesi veya fiziksel elektrik kesintisi güvencesi değildir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JournalFrameFileTest {
    @TempDir Path directory;
    private ArchiveTestKeys keys;
    @BeforeAll void keys()throws Exception {keys=new ArchiveTestKeys();}
    @Test void storesOnlyEncryptedFramesAndReadsAnOrderedVerifiedChain()throws Exception {
        var path=directory.resolve("chain.odtj");var id=UUID.randomUUID();
        try(var writer=JournalFrameFile.create(path,id,keys.recipient("recipient"),keys.signing("sender"))) {
            assertEquals(0,writer.appendDurable(bytes("first confidential event")).sequence());
            assertEquals(1,writer.appendDurable(bytes("second confidential event")).sequence());
        }
        var rows=new ArrayList<String>();var result=JournalFrameFile.scan(path,keys,(context,payload)->rows.add(new String(payload,StandardCharsets.UTF_8)));
        assertEquals(id,result.runId());assertEquals(2,result.frameCount());assertEquals(List.of("first confidential event","second confidential event"),rows);
        assertFalse(new String(Files.readAllBytes(path),StandardCharsets.ISO_8859_1).contains("confidential"));
    }
    @Test void existingFileIsNeverOverwrittenOrReopenedForAppend()throws Exception {
        var path=directory.resolve("existing.odtj");Files.writeString(path,"existing content");
        assertThrows(IOException.class,()->JournalFrameFile.create(path,UUID.randomUUID(),keys.recipient("recipient"),keys.signing("sender")));
        assertEquals("existing content",Files.readString(path));
    }
    @Test void aLiveWriterCannotBeScannedAsACompletedJournal()throws Exception {
        var path=directory.resolve("live.odtj");
        try(var writer=JournalFrameFile.create(path,UUID.randomUUID(),keys.recipient("recipient"),keys.signing("sender"))) {
            writer.appendDurable(bytes("live"));assertThrows(IOException.class,()->JournalFrameFile.scan(path,keys,(context,payload)->fail("Live journal exposed a frame")));
        }
        assertEquals(1,JournalFrameFile.scan(path,keys,(context,payload)->{}).frameCount());
    }
    @Test void rejectsTornChangedReorderedAndOversizedFrames()throws Exception {
        var original=directory.resolve("original.odtj");
        try(var writer=JournalFrameFile.create(original,UUID.randomUUID(),keys.recipient("recipient"),keys.signing("sender"))){writer.appendDurable(bytes("first"));writer.appendDurable(bytes("second"));}
        var data=Files.readAllBytes(original);int second=28+ByteBuffer.wrap(data,24,4).getInt();
        for(String mutation:List.of("torn","changed","order","length","run")) {
            byte[] changed=data.clone();
            switch(mutation) {
                case "torn"->changed=Arrays.copyOf(data,data.length-1);
                case "changed"->changed[second+30]^=1;
                case "length"->ByteBuffer.wrap(changed,24,4).putInt(Integer.MAX_VALUE);
                case "run"->changed[12]^=1;
                case "order"->{var output=new ByteArrayOutputStream();output.write(data,0,24);output.write(data,second,data.length-second);output.write(data,24,second-24);changed=output.toByteArray();}
            }
            var path=directory.resolve(mutation+".odtj");Files.write(path,changed);
            assertThrows(IOException.class,()->JournalFrameFile.scan(path,keys,(context,payload)->{}),mutation);
        }
    }
    @Test void closedOrFailedWriterCannotAcknowledgeAnotherEvent()throws Exception {
        var closed=JournalFrameFile.create(directory.resolve("closed.odtj"),UUID.randomUUID(),keys.recipient("recipient"),keys.signing("sender"));closed.close();assertThrows(IOException.class,()->closed.appendDurable(bytes("no")));
        try(var failed=JournalFrameFile.create(directory.resolve("failed.odtj"),UUID.randomUUID(),keys.recipient("recipient"),keys.signing("sender"))) {
            assertThrows(IOException.class,()->failed.appendDurable(new byte[4*1024*1024+1]));assertThrows(IOException.class,()->failed.appendDurable(bytes("no")));
        }
    }
    private byte[] bytes(String value){return value.getBytes(StandardCharsets.UTF_8);}
}
