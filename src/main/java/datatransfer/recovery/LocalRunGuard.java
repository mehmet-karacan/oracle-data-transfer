package datatransfer.recovery;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.model.TargetIdentity;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * Oracle Data Transfer paket, hedef ve plan için yerel çalışma hakkını kalıcı kaydeder ve işlem boyunca kilitler.
 * Kapanış kayıt dosyasını silmez. Aynı planın sonraki denemesi yeni önizleme veya açık kurtarma incelemesi gerektirir.
 * Yerel kayıt silinmesi, başka bilgisayar ve donanım kaybı karşısında tek uygulama garantisi vermez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class LocalRunGuard implements AutoCloseable {
    private final RunBinding binding;
    private final FileChannel channel;
    private final FileLock lock;
    private final byte[] claim;
    private boolean closed;
    private LocalRunGuard(RunBinding binding,FileChannel channel,FileLock lock,byte[] claim){this.binding=binding;this.channel=channel;this.lock=lock;this.claim=claim;}

    /** Aynı kapsamın daha önce kaydedilmediğini kilit altında denetler. Başarısız yazımın izini silmez. */
    public static LocalRunGuard acquire(Path directory,RunBinding binding)throws IOException {
        Objects.requireNonNull(directory);Objects.requireNonNull(binding);FileChannel channel=null;
        try {
            var root=directory.toAbsolutePath().normalize();Files.createDirectories(root);
            if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))throw invalid();
            byte[] scope=new ObjectMapper().writeValueAsBytes(new Scope(binding.packageId(),binding.target(),binding.planHash()));
            String identity=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(scope));
            var path=root.resolve(identity+".claim");
            channel=FileChannel.open(path,StandardOpenOption.CREATE,StandardOpenOption.READ,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
            var lock=channel.tryLock();if(lock==null||channel.size()!=0)throw invalid();
            byte[] claim=("ODTCLAIM1\n"+binding.runId()+"\n"+identity+"\n").getBytes(StandardCharsets.US_ASCII);
            var buffer=ByteBuffer.wrap(claim);while(buffer.hasRemaining())if(channel.write(buffer)<=0)throw invalid();channel.force(true);
            return new LocalRunGuard(binding,channel,lock,claim);
        }catch(IOException|RuntimeException|NoSuchAlgorithmException error) {
            if(channel!=null)try{channel.close();}catch(IOException ignored){}throw invalid();
        }
    }
    /** Yürütücü DML ve commit öncesinde aynı çalışma hakkının hâlâ tutulduğunu denetler. */
    public synchronized void requireHeld(RunBinding expected)throws IOException {
        try {
            if(closed||!binding.equals(expected)||!channel.isOpen()||!lock.isValid()||channel.size()!=claim.length)throw invalid();
            var buffer=ByteBuffer.allocate(claim.length);long position=0;
            while(buffer.hasRemaining()){int count=channel.read(buffer,position);if(count<=0)throw invalid();position+=count;}
            if(!Arrays.equals(claim,buffer.array()))throw invalid();
        }catch(IOException|RuntimeException error){throw invalid();}
    }
    /** Kilidi bırakır ve kalıcı çalışma kaydını korur. Kapatmak tekrar uygulama izni vermez. */
    @Override public synchronized void close()throws IOException {
        if(closed)return;closed=true;try{channel.close();}catch(IOException error){throw invalid();}
    }
    private static IOException invalid(){return new IOException("Yerel çalışma hakkı alınamadı veya korunamadı. Önceki çalışma kaydı ve kurtarma durumu incelenmelidir.");}

    /**
     * Günlük dosya adından ve çalışma UUID değerinden bağımsız kilit kapsamını özetleme için taşır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Scope(UUID packageId,TargetIdentity target,String planHash){}
}
