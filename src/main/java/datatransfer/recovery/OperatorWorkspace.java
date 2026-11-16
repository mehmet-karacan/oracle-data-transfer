package datatransfer.recovery;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;

/**
 * Oracle Data Transfer günlüklerini ve kalıcı çalışma haklarını yalnız operatöre açık işaretli klasörde tutar.
 * Var olan işaretsiz klasörü sahiplenmez. Bağlantılı yolları, değişen klasör işaretlerini ve genişlemiş izinleri reddeder.
 * Dosya silmez. Aynı kullanıcı veya yönetici yetkisiyle eşzamanlı müdahaleye karşı işletim sistemi yalıtımı sağlamaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OperatorWorkspace {
    private static final byte[] MARKER="ODT-WORKSPACE-1\n".getBytes(StandardCharsets.US_ASCII);
    private static final List<String> CHILDREN=List.of("claims","runs","clients");
    private final Path root;private final UserPrincipal owner;private final Map<Path,Object> identities;
    private OperatorWorkspace(Path root,UserPrincipal owner,Map<Path,Object> identities){this.root=root;this.owner=owner;this.identities=Map.copyOf(identities);}

    /** Yeni özel klasörü oluşturur veya önceki işaretli klasörü değişiklik yapmadan doğrular. Üst klasör mevcut olmalıdır. */
    public static OperatorWorkspace openOrCreate(Path requested)throws IOException {return open(requested,true);}
    /** Yalnız var olan işaretli klasörü doğrular. Eksik kökü veya alt klasörleri oluşturmaz. */
    public static OperatorWorkspace openExisting(Path requested)throws IOException {return open(requested,false);}
    private static OperatorWorkspace open(Path requested,boolean create)throws IOException {
        try {
            Path root=requested.toAbsolutePath().normalize();if(root.getParent()==null)throw invalid();
            safeDirectory(root.getParent());var owner=root.getFileSystem().getUserPrincipalLookupService().lookupPrincipalByName(System.getProperty("user.name"));
            if(Files.notExists(root,LinkOption.NOFOLLOW_LINKS)) {
                if(!create)throw invalid();
                createPrivateDirectory(root,owner);
                for(String name:CHILDREN)createPrivateDirectory(root.resolve(name),owner);
                Path marker=root.resolve(".odt-workspace");
                FileAttribute<?>[] attributes=Files.getFileAttributeView(root,PosixFileAttributeView.class)!=null
                    ?new FileAttribute<?>[]{PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))}:new FileAttribute<?>[0];
                try(var channel=FileChannel.open(marker,Set.of(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS),attributes)) {
                    var bytes=ByteBuffer.wrap(MARKER);while(bytes.hasRemaining())if(channel.write(bytes)<=0)throw invalid();channel.force(true);
                }
            }
            // İşaret en son yayınlanır. Eksik ilk oluşturma sonraki çağrıda kendiliğinden sahiplenilmez.
            var identities=new LinkedHashMap<Path,Object>();verifyDirectory(root,owner);identities.put(root,fileKey(root));
            for(String name:CHILDREN){Path path=root.resolve(name);verifyDirectory(path,owner);identities.put(path,fileKey(path));}
            Path marker=root.resolve(".odt-workspace");verifyMarker(marker,owner);identities.put(marker,fileKey(marker));
            return new OperatorWorkspace(root,owner,identities);
        }catch(IOException|RuntimeException failure){throw invalid();}
    }
    /** Klasör işaretlerinin ve desteklenen dosya kimliklerinin değişmediğini, özel erişimin korunduğunu yeniden doğrular. */
    public void requireSafe()throws IOException {
        try {
            verifyDirectory(root,owner);for(String name:CHILDREN)verifyDirectory(root.resolve(name),owner);verifyMarker(root.resolve(".odt-workspace"),owner);
            for(var entry:identities.entrySet())if(!entry.getValue().equals(fileKey(entry.getKey())))throw invalid();
        }catch(IOException|RuntimeException failure){throw invalid();}
    }
    /** Tekrar uygulama korumasının kalıcı kayıt klasörünü doğrulayıp verir. */
    public Path claims()throws IOException {requireSafe();return root.resolve("claims");}
    /** Her çalışmanın kendi günlüğünü saklayacağı üst klasörü doğrulayıp verir. */
    public Path runs()throws IOException {requireSafe();return root.resolve("runs");}
    /** Yerel SQL istemcilerinin özel geçici klasörlerini oluşturacağı üst konumu verir. */
    public Path clients()throws IOException {requireSafe();return root.resolve("clients");}
    /** Yeni UUID altında özel çalışma klasörü oluşturur. Önceki çalışma klasörünü tekrar açmaz veya silmez. */
    public RunDirectory createRun(UUID runId)throws IOException {
        try {
            Objects.requireNonNull(runId);requireSafe();Path path=root.resolve("runs").resolve(runId.toString());createPrivateDirectory(path,owner);requireSafe();verifyDirectory(path,owner);
            return inspectRun(runId);
        }catch(IOException|RuntimeException failure){throw invalid();}
    }
    /** Mevcut UUID klasörünün işaretini ve varsa günlük yolunun özel erişimini denetler. Dosya oluşturmaz. */
    public RunDirectory inspectRun(UUID runId)throws IOException {
        try {
            Objects.requireNonNull(runId);requireSafe();Path path=root.resolve("runs").resolve(runId.toString());verifyDirectory(path,owner);
            String marker=directoryMarker(path);Path journal=path.resolve("journal.odtj");
            if(Files.exists(journal,LinkOption.NOFOLLOW_LINKS)) {
                safePath(journal);if(!Files.readAttributes(journal,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).isRegularFile())throw invalid();verifyPermissions(journal,owner,false);
            }
            return new RunDirectory(path,journal,marker);
        }catch(IOException|RuntimeException failure){throw invalid();}
    }
    private static void createPrivateDirectory(Path path,UserPrincipal owner)throws IOException {
        safeDirectory(path.getParent());
        if(Files.getFileAttributeView(path.getParent(),PosixFileAttributeView.class)!=null)
            Files.createDirectory(path,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        else {
            Files.createDirectory(path);safeDirectory(path);if(!Files.getOwner(path,LinkOption.NOFOLLOW_LINKS).equals(owner))throw invalid();
            var acl=Files.getFileAttributeView(path,AclFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);if(acl==null)throw invalid();
            acl.setAcl(List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner).setPermissions(EnumSet.allOf(AclEntryPermission.class))
                .setFlags(AclEntryFlag.FILE_INHERIT,AclEntryFlag.DIRECTORY_INHERIT).build()));
        }
        verifyDirectory(path,owner);
        Path identity=path.resolve(".odt-directory");
        FileAttribute<?>[] attributes=Files.getFileAttributeView(path,PosixFileAttributeView.class)!=null
            ?new FileAttribute<?>[]{PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))}:new FileAttribute<?>[0];
        try(var channel=FileChannel.open(identity,Set.of(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS),attributes)) {
            var bytes=ByteBuffer.wrap(UUID.randomUUID().toString().getBytes(StandardCharsets.US_ASCII));
            while(bytes.hasRemaining())if(channel.write(bytes)<=0)throw invalid();channel.force(true);
        }
    }
    private static void safePath(Path path)throws IOException {
        if(Files.isSymbolicLink(path)||!path.toRealPath(LinkOption.NOFOLLOW_LINKS).equals(path.toRealPath()))throw invalid();
    }
    private static void safeDirectory(Path path)throws IOException {
        safePath(path);if(!Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).isDirectory())throw invalid();
    }
    private static void verifyDirectory(Path path,UserPrincipal owner)throws IOException {safeDirectory(path);verifyPermissions(path,owner,true);}
    private static void verifyPermissions(Path path,UserPrincipal owner,boolean directory)throws IOException {
        if(!Files.getOwner(path,LinkOption.NOFOLLOW_LINKS).equals(owner))throw invalid();
        var acl=Files.getFileAttributeView(path,AclFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);
        if(acl!=null) {
            var entries=acl.getAcl();if(entries.isEmpty())throw invalid();boolean ownerAccess=false;
            for(var entry:entries) {
                if(entry.type()!=AclEntryType.ALLOW||!entry.principal().equals(owner))throw invalid();
                if(!entry.flags().contains(AclEntryFlag.INHERIT_ONLY)&&entry.permissions().containsAll(EnumSet.allOf(AclEntryPermission.class)))ownerAccess=true;
            }
            if(!ownerAccess)throw invalid();
        }else {
            var posix=Files.getFileAttributeView(path,PosixFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);if(posix==null)throw invalid();
            if(!posix.readAttributes().permissions().equals(PosixFilePermissions.fromString(directory?"rwx------":"rw-------")))throw invalid();
        }
    }
    private static void verifyMarker(Path path,UserPrincipal owner)throws IOException {
        safePath(path);if(!Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).isRegularFile())throw invalid();verifyPermissions(path,owner,false);
        try(var input=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){if(!Arrays.equals(MARKER,input.readNBytes(MARKER.length+1)))throw invalid();}
    }
    private static Object fileKey(Path path)throws IOException {
        var attributes=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        // Windows sağlayıcısı fileKey vermeyebilir. Özel klasör işareti yeni oluşturulmuş klasörü ayırt eder.
        if(!attributes.isDirectory())return Optional.ofNullable(attributes.fileKey());
        return List.of(Optional.ofNullable(attributes.fileKey()),directoryMarker(path));
    }
    private static String directoryMarker(Path path)throws IOException {
        Path marker=path.resolve(".odt-directory");safePath(marker);
        if(!Files.readAttributes(marker,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).isRegularFile())throw invalid();
        verifyPermissions(marker,Files.getOwner(path,LinkOption.NOFOLLOW_LINKS),false);
        byte[] bytes;try(var input=Files.newInputStream(marker,LinkOption.NOFOLLOW_LINKS)){bytes=input.readNBytes(37);}
        if(bytes.length!=36)throw invalid();String token=new String(bytes,StandardCharsets.US_ASCII);
        if(!UUID.fromString(token).toString().equals(token))throw invalid();
        return token;
    }
    private static IOException invalid(){return new IOException("Operatör çalışma klasörü doğrulanamadı. İşaret, sahiplik, özel erişim veya dosya yolu değişmiş olabilir.");}
    /**
     * Doğrulanmış çalışma klasörünü, sabit günlük yolunu ve klasöre özgü işareti verir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public record RunDirectory(Path directory,Path journal,String marker){}
}
