package datatransfer.archive;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer önizleme ve karar belgelerinin gerçek kriptografiyle tam doğrulanmasını sınar.
 * Geçici dosya ve ayrı test anahtarları kullanır. Veritabanı veya gerçek operatör sırrı içermez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperatorDocumentStoreTest {
    @TempDir Path directory;
    private ArchiveTestKeys keys;
    private final OperatorDocumentStore store=new OperatorDocumentStore();
    @BeforeAll void keys()throws Exception {keys=new ArchiveTestKeys();}

    @Test void streamsAcrossEncryptedChunksAndKeepsDocumentKindBound()throws Exception {
        byte[] data=new byte[4*1024*1024+129];new Random(71).nextBytes(data);
        Path path=directory.resolve("preview.odto");
        var descriptor=store.write(OperatorDocumentStore.Kind.PREVIEW,out->out.write(data),data.length,keys.recipient("recipient"),keys.signing("sender"),path);
        try(var document=store.open(path,OperatorDocumentStore.Kind.PREVIEW,keys,data.length);var input=document.openStream()) {
            assertEquals(data.length,document.byteCount());assertEquals(descriptor.documentId(),document.documentId());assertEquals(descriptor.sha256(),document.sha256());
            assertArrayEquals(data,input.readAllBytes());document.verifyUnchanged();
        }
        assertThrows(IOException.class,()->store.open(path,OperatorDocumentStore.Kind.PLAN,keys,data.length));
        assertThrows(IOException.class,()->new PackageVerifier().verify(path,keys));
        assertThrows(IOException.class,()->store.open(path,OperatorDocumentStore.Kind.PREVIEW,keys,data.length-1));
    }

    @Test void neverPublishesFailedOrOversizedWriterAndNeverOverwrites()throws Exception {
        Path existing=directory.resolve("existing.odto");Files.writeString(existing,"keep");
        assertThrows(IOException.class,()->store.write(OperatorDocumentStore.Kind.PLAN,out->out.write(1),1,keys.recipient("recipient"),keys.signing("sender"),existing));
        assertEquals("keep",Files.readString(existing));
        Path failure=directory.resolve("failure.odto");
        assertThrows(IOException.class,()->store.write(OperatorDocumentStore.Kind.PLAN,out->{out.write(new byte[4*1024*1024]);throw new IOException("private-producer-data");},8*1024*1024,keys.recipient("recipient"),keys.signing("sender"),failure));
        assertFalse(Files.exists(failure));
        var error=assertThrows(IOException.class,()->store.write(OperatorDocumentStore.Kind.PLAN,out->out.write(new byte[1025]),1024,keys.recipient("recipient"),keys.signing("sender"),failure));
        assertNull(error.getCause());assertFalse(error.toString().contains("private-producer-data"));assertFalse(Files.exists(failure));
        try(var files=Files.list(directory)){assertFalse(files.anyMatch(path->path.getFileName().toString().endsWith(".partial")));}
    }

    @Test void rejectsWrongKeysCorruptTailAndPostVerificationMutation()throws Exception {
        Path path=directory.resolve("changed.odto");byte[] data=new byte[4*1024*1024+321];new Random(37).nextBytes(data);
        store.write(OperatorDocumentStore.Kind.DECISIONS,out->out.write(data),data.length,keys.recipient("recipient"),keys.signing("sender"),path);
        var wrong=new ArchiveTestKeys();assertThrows(IOException.class,()->store.open(path,OperatorDocumentStore.Kind.DECISIONS,wrong,data.length));
        byte[] original=Files.readAllBytes(path);Path corrupt=directory.resolve("corrupt.odto");byte[] altered=original.clone();altered[altered.length-21]^=1;Files.write(corrupt,altered);
        assertThrows(IOException.class,()->store.open(corrupt,OperatorDocumentStore.Kind.DECISIONS,keys,data.length));
        Path lateChunk=directory.resolve("late-chunk.odto");altered=original.clone();
        int firstLength=java.nio.ByteBuffer.wrap(altered,24,4).getInt();altered[32+firstLength+100]^=1;Files.write(lateChunk,altered);
        assertThrows(IOException.class,()->store.open(lateChunk,OperatorDocumentStore.Kind.DECISIONS,keys,data.length));
        try(var verified=store.open(path,OperatorDocumentStore.Kind.DECISIONS,keys,data.length)) {
            var modified=Files.getLastModifiedTime(path);
            try(var file=new RandomAccessFile(path.toFile(),"rw")){file.seek(40);int previous=file.read();file.seek(40);file.write(previous^1);}
            Files.setLastModifiedTime(path,modified);
            assertThrows(IOException.class,verified::verifyUnchanged);
            assertThrows(IOException.class,verified::openStream);
        }
    }

    @Test void closedDocumentStopsStreamsAndSharedRsaRolesAreRejected()throws Exception {
        Path path=directory.resolve("closed.odto");byte[] plain="private-preview-marker".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        store.write(OperatorDocumentStore.Kind.PREVIEW,out->out.write(plain),plain.length,keys.recipient("recipient"),keys.signing("sender"),path);
        assertFalse(new String(Files.readAllBytes(path),java.nio.charset.StandardCharsets.ISO_8859_1).contains("private-preview-marker"));
        var verified=store.open(path,OperatorDocumentStore.Kind.PREVIEW,keys,plain.length);var stream=verified.openStream();verified.close();
        assertThrows(IOException.class,stream::read);assertThrows(IOException.class,verified::openStream);stream.close();
        Path shared=directory.resolve("shared.odto");
        assertThrows(IOException.class,()->store.write(OperatorDocumentStore.Kind.PLAN,out->out.write(plain),plain.length,keys.recipient("recipient"),new SigningKey("sender",keys.recipientPrivate("recipient")),shared));
        assertFalse(Files.exists(shared));
    }
}
