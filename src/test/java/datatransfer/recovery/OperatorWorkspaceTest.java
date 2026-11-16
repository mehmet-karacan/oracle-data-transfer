package datatransfer.recovery;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer çalışma klasörünün gerçek dosya izinlerini ve Windows junction sınırlarını sınar.
 * Bütün nesneler geçici test klasöründedir. Var olan kullanıcı klasörlerine dokunmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OperatorWorkspaceTest {
    @TempDir Path directory;
    @Test void openingExistingWorkspaceNeverCreatesMissingDirectory()throws Exception {
        Path missing=directory.resolve("missing");assertThrows(IOException.class,()->OperatorWorkspace.openExisting(missing));assertFalse(Files.exists(missing));
        var created=OperatorWorkspace.openOrCreate(missing);assertEquals(created.runs(),OperatorWorkspace.openExisting(missing).runs());
    }
    @Test void createsPrivateMarkedWorkspaceAndSeparateNewRunDirectories()throws Exception {
        Path root=directory.resolve("workspace");var workspace=OperatorWorkspace.openOrCreate(root);workspace.requireSafe();
        assertPrivate(root);assertPrivate(workspace.claims());assertPrivate(workspace.clients());assertPrivate(workspace.runs());
        UUID id=UUID.randomUUID();var run=workspace.createRun(id);assertEquals(root.resolve("runs").resolve(id.toString()),run.directory());
        assertEquals(run.directory().resolve("journal.odtj"),run.journal());assertPrivate(run.directory());assertFalse(Files.exists(run.journal()));
        Files.writeString(workspace.claims().resolve("retained.claim"),"claim");
        var reopened=OperatorWorkspace.openOrCreate(root);assertEquals("claim",Files.readString(reopened.claims().resolve("retained.claim")));
        assertThrows(IOException.class,()->reopened.createRun(id));assertTrue(Files.exists(run.directory()));
    }
    @Test void doesNotAdoptOrChangePermissionsOfUnmarkedExistingDirectory()throws Exception {
        Path root=Files.createDirectory(directory.resolve("unrelated"));Files.writeString(root.resolve("sentinel"),"keep");
        Object permissions=permissions(root);assertThrows(IOException.class,()->OperatorWorkspace.openOrCreate(root));
        assertEquals(permissions,permissions(root));assertEquals("keep",Files.readString(root.resolve("sentinel")));
        try(var files=Files.list(root)){assertEquals(1,files.count());}
    }
    @Test void detectsChangedMarkerAndReplacedManagedDirectory()throws Exception {
        Path root=directory.resolve("changed");var workspace=OperatorWorkspace.openOrCreate(root);Path claims=workspace.claims();
        Object permissions=permissions(claims);Files.move(claims,root.resolve("old-claims"));Files.createDirectory(claims);setPermissions(claims,permissions);
        assertThrows(IOException.class,workspace::requireSafe);
        Path second=directory.resolve("marker");var other=OperatorWorkspace.openOrCreate(second);Files.writeString(second.resolve(".odt-workspace"),"invalid");
        assertThrows(IOException.class,other::requireSafe);assertThrows(IOException.class,()->OperatorWorkspace.openOrCreate(second));
    }
    @Test void rejectsBroadenedPermissionsWithoutRepairingExistingFolder()throws Exception {
        Path root=directory.resolve("permissions");var workspace=OperatorWorkspace.openOrCreate(root);var acl=Files.getFileAttributeView(root,AclFileAttributeView.class);
        if(acl!=null) {
            var entries=new ArrayList<>(acl.getAcl());var owner=Files.getOwner(root);
            var other=Files.getFileAttributeView(directory,AclFileAttributeView.class).getAcl().stream()
                .map(AclEntry::principal).filter(principal->!principal.equals(owner)).findFirst().orElseThrow();
            entries.add(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(other).setPermissions(AclEntryPermission.READ_DATA).build());acl.setAcl(entries);
        }else Files.setPosixFilePermissions(root,PosixFilePermissions.fromString("rwxr-x---"));
        Object broadened=permissions(root);assertThrows(IOException.class,workspace::requireSafe);assertThrows(IOException.class,()->OperatorWorkspace.openOrCreate(root));assertEquals(broadened,permissions(root));
    }
    @Test void rejectsRootAndAncestorJunctionsBeforeCreatingAnythingInTarget()throws Exception {
        Path destination=Files.createDirectory(directory.resolve("outside"));Files.writeString(destination.resolve("sentinel"),"keep");
        Path link=directory.resolve("junction");junction(link,destination);
        try {
            assertThrows(IOException.class,()->OperatorWorkspace.openOrCreate(link));
            assertThrows(IOException.class,()->OperatorWorkspace.openOrCreate(link.resolve("new-workspace")));
            assertEquals("keep",Files.readString(destination.resolve("sentinel")));try(var files=Files.list(destination)){assertEquals(1,files.count());}
        }finally{Files.delete(link);}
    }
    private void junction(Path link,Path target)throws Exception {
        if(System.getProperty("os.name").startsWith("Windows")) {
            var process=new ProcessBuilder("cmd.exe","/c","mklink","/J",link.toString(),target.toString()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if(!process.waitFor(10,TimeUnit.SECONDS)){process.destroyForcibly();fail("Test junction süresi aşıldı.");}assertEquals(0,process.exitValue(),"Test junction oluşturulamadı.");
        }else Files.createSymbolicLink(link,target);
    }
    private Object permissions(Path path)throws IOException {var acl=Files.getFileAttributeView(path,AclFileAttributeView.class);return acl!=null?acl.getAcl():Files.getPosixFilePermissions(path);}
    @SuppressWarnings("unchecked") private void setPermissions(Path path,Object permissions)throws IOException {
        var acl=Files.getFileAttributeView(path,AclFileAttributeView.class);if(acl!=null)acl.setAcl((List<AclEntry>)permissions);else Files.setPosixFilePermissions(path,(Set<PosixFilePermission>)permissions);
    }
    private void assertPrivate(Path path)throws IOException {
        var acl=Files.getFileAttributeView(path,AclFileAttributeView.class);
        if(acl!=null){var owner=Files.getOwner(path);assertFalse(acl.getAcl().isEmpty());for(var entry:acl.getAcl()){assertEquals(AclEntryType.ALLOW,entry.type());assertEquals(owner,entry.principal());}}
        else assertEquals(PosixFilePermissions.fromString("rwx------"),Files.getPosixFilePermissions(path));
    }
}
