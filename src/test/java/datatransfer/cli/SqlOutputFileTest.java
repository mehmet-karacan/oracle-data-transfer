package datatransfer.cli;

import datatransfer.recovery.OperatorWorkspace;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.MessageDigest;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer açık SQL dosyasının yalnız tam yazımda ve özel çalışma klasöründe yayımlandığını sınar.
 * Gerçek yerel dosya, izin, UTF-8 sınırı ve üzerine yazmama davranışını kullanır. Veritabanına bağlanmaz.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class SqlOutputFileTest {
    @TempDir Path directory;
    @Test void publishesCompleteUtf8WithPrivateAccessAndAnIndependentDigest()throws Exception {
        var workspace=OperatorWorkspace.openOrCreate(directory.resolve("workspace"));var id=UUID.randomUUID();var run=workspace.createRun(id);
        String content="Oracle Data Transfer\nğ😀İ&'\n";byte[] expected=content.getBytes(StandardCharsets.UTF_8);
        var result=new SqlOutputFile(workspace,id).write(writer->writer.write(content),expected.length);
        assertEquals(run.directory().resolve("transfer.sql"),result.path());assertEquals(expected.length,result.byteCount());assertArrayEquals(expected,Files.readAllBytes(result.path()));
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(expected)),result.sha256());
        var acl=Files.getFileAttributeView(result.path(),AclFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);
        if(acl!=null){assertFalse(acl.getAcl().isEmpty());for(var entry:acl.getAcl()){assertEquals(AclEntryType.ALLOW,entry.type());assertEquals(Files.getOwner(result.path()),entry.principal());}}
        else assertEquals(PosixFilePermissions.fromString("rw-------"),Files.getPosixFilePermissions(result.path()));
        assertEquals(Set.of(".odt-directory","transfer.sql"),names(run.directory()));
    }
    @Test void producerFailureAndUtf8ByteOverflowLeaveNoPublishedOrPartialSql()throws Exception {
        var workspace=OperatorWorkspace.openOrCreate(directory.resolve("workspace"));var first=UUID.randomUUID();var a=workspace.createRun(first);
        assertThrows(IOException.class,()->new SqlOutputFile(workspace,first).write(writer->{writer.write("partial");throw new IOException("test failure");},100));
        assertEquals(Set.of(".odt-directory"),names(a.directory()));
        var second=UUID.randomUUID();var b=workspace.createRun(second);
        assertThrows(IOException.class,()->new SqlOutputFile(workspace,second).write(writer->writer.write("ğ😀"),5));assertEquals(Set.of(".odt-directory"),names(b.directory()));
    }
    @Test void neverReplacesExistingOrConcurrentlyCreatedDestination()throws Exception {
        var workspace=OperatorWorkspace.openOrCreate(directory.resolve("workspace"));var first=UUID.randomUUID();var a=workspace.createRun(first);var existing=a.directory().resolve("transfer.sql");
        Files.writeString(existing,"existing");assertThrows(IOException.class,()->new SqlOutputFile(workspace,first).write(writer->writer.write("replace"),100));assertEquals("existing",Files.readString(existing));
        var second=UUID.randomUUID();var b=workspace.createRun(second);var raced=b.directory().resolve("transfer.sql");
        assertThrows(IOException.class,()->new SqlOutputFile(workspace,second).write(writer->{writer.write("replace");Files.writeString(raced,"racer",StandardOpenOption.CREATE_NEW);},100));
        assertEquals("racer",Files.readString(raced));assertEquals(Set.of(".odt-directory","transfer.sql"),names(b.directory()));
    }
    @Test void changedRunMarkerPreventsPublication()throws Exception {
        var workspace=OperatorWorkspace.openOrCreate(directory.resolve("workspace"));var id=UUID.randomUUID();var run=workspace.createRun(id);
        assertThrows(IOException.class,()->new SqlOutputFile(workspace,id).write(writer->{writer.write("partial");Files.writeString(run.directory().resolve(".odt-directory"),UUID.randomUUID().toString());},100));
        assertFalse(Files.exists(run.directory().resolve("transfer.sql")));
    }
    private static Set<String> names(Path directory)throws IOException {
        try(var files=Files.list(directory)){return files.map(path->path.getFileName().toString()).collect(java.util.stream.Collectors.toSet());}
    }
}
