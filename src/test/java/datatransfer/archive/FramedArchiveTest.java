package datatransfer.archive;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Yapay şifreli çerçeve baytlarıyla kapsayıcı sınırlarını, kesilmeyi ve dosya yaşam süresini sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class FramedArchiveTest {
    @TempDir Path directory;
    private final UUID id=UUID.randomUUID();
    private Path sample()throws Exception {
        Path path=directory.resolve(UUID.randomUUID()+".odtp");
        try(var writer=FramedArchive.create(path,id)){writer.chunk(bytes("first"));writer.chunk(bytes("second"));writer.finish(bytes("manifest"));}return path;
    }
    @Test void readsExactFramesAndNeverOverwritesAnExistingFile()throws Exception {
        Path path=sample();
        try(var reader=FramedArchive.open(path)){assertEquals(id,reader.packageId());assertEquals(2,reader.chunkCount());assertArrayEquals(bytes("first"),reader.readChunk(0));assertArrayEquals(bytes("second"),reader.readChunk(1));assertArrayEquals(bytes("manifest"),reader.readManifest());}
        byte[] original=Files.readAllBytes(path);assertThrows(IOException.class,()->FramedArchive.create(path,id));assertArrayEquals(original,Files.readAllBytes(path));
    }
    @Test void rejectsTruncationExtraDataNegativeLengthAndWrongFooterCount()throws Exception {
        byte[] good=Files.readAllBytes(sample());var corrupt=new ArrayList<byte[]>();
        corrupt.add(Arrays.copyOf(good,good.length-1));corrupt.add(Arrays.copyOf(good,good.length+1));
        var negative=good.clone();ByteBuffer.wrap(negative).putInt(24,-1);corrupt.add(negative);
        var overflow=good.clone();ByteBuffer.wrap(overflow).putInt(24,Integer.MAX_VALUE);corrupt.add(overflow);
        var count=good.clone();ByteBuffer.wrap(count).putInt(count.length-4,3);corrupt.add(count);
        var offset=good.clone();ByteBuffer.wrap(offset).putLong(offset.length-12,25);corrupt.add(offset);
        var magic=good.clone();magic[0]='X';corrupt.add(magic);
        for(byte[] bad:corrupt){Path path=directory.resolve(UUID.randomUUID()+".odtp");Files.write(path,bad);assertThrows(IOException.class,()->FramedArchive.open(path));}
    }
    @Test void rejectsUnfinishedAndTooManyFramesAndOversizedCiphertext()throws Exception {
        Path path=directory.resolve("partial.odtp");try(var writer=FramedArchive.create(path,id)){writer.chunk(bytes("partial"));}
        assertThrows(IOException.class,()->FramedArchive.open(path));
        try(var writer=FramedArchive.create(directory.resolve("limit.odtp"),id)) {
            assertThrows(IOException.class,()->writer.chunk(new byte[6*1024*1024+1]));
            assertThrows(IOException.class,()->writer.finish(new byte[17*1024*1024+1]));
        }
        try(var writer=FramedArchive.create(directory.resolve("count.odtp"),id)) {
            for(int i=0;i<8191;i++)writer.chunk(new byte[]{1});assertThrows(IOException.class,()->writer.chunk(new byte[]{1}));
        }
    }
    @Test void detectsFileReplacementMetadataAndClosedReaders()throws Exception {
        Path path=sample();var reader=FramedArchive.open(path);
        var modified=Files.getLastModifiedTime(path);Files.setLastModifiedTime(path,java.nio.file.attribute.FileTime.fromMillis(modified.toMillis()+2000));
        assertThrows(IOException.class,()->reader.readChunk(0));reader.close();assertThrows(IOException.class,reader::readManifest);
    }
    private byte[] bytes(String value){return value.getBytes(StandardCharsets.US_ASCII);}
}
