package datatransfer.cli;

import datatransfer.recovery.OperatorWorkspace;
import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.util.*;

/**
 * Oracle Data Transfer açık SQL dosyasını özel çalışma klasöründe sınırlı UTF-8 akışıyla üretir.
 * Tam yazımı diske zorladıktan sonra hard link ile üzerine yazmadan yayımlar. Kısmi dosyayı temizler.
 * SQL çalıştırmaz. Dosya açık iş verisi içerir ve çalışma günlüğüyle birlikte operatörün sorumluluğundadır.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
final class SqlOutputFile {
    private final OperatorWorkspace workspace;private final UUID runId;
    SqlOutputFile(OperatorWorkspace workspace,UUID runId){this.workspace=Objects.requireNonNull(workspace);this.runId=Objects.requireNonNull(runId);}
    /** Yalnız bu çalışmanın transfer.sql dosyasını üretir. Mevcut hedefe ve doğrulanamayan klasöre yazmaz. */
    Descriptor write(Content producer,long maximum)throws IOException {
        Objects.requireNonNull(producer);if(maximum<1||maximum>1_073_741_824L)throw new IOException("SQL dosya sınırı geçersiz.");
        var run=workspace.inspectRun(runId);Path target=run.directory().resolve("transfer.sql");
        if(Files.exists(target,LinkOption.NOFOLLOW_LINKS))throw new FileAlreadyExistsException("SQL çıktı dosyası zaten var.");
        Path partial=run.directory().resolve(".sql-"+UUID.randomUUID()+".partial");BoundOutput output;
        FileAttribute<?>[] attributes=Files.getFileAttributeView(run.directory(),PosixFileAttributeView.class)!=null
            ?new FileAttribute<?>[]{PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))}:new FileAttribute<?>[0];
        try {
            try(var channel=FileChannel.open(partial,Set.of(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS),attributes)) {
                output=new BoundOutput(Channels.newOutputStream(channel),maximum);
                try(var writer=new BufferedWriter(new OutputStreamWriter(output,StandardCharsets.UTF_8))) {
                    producer.write(writer);writer.flush();if(output.count==0)throw new IOException("SQL dosyası boş.");channel.force(true);
                }
            }
            var current=workspace.inspectRun(runId);if(!current.marker().equals(run.marker()))throw new IOException("SQL çalışma klasörü değişti.");
            // ATOMIC_MOVE mevcut hedefi bazı sağlayıcılarda değiştirebilir. Hard link CREATE_NEW gibi çakışmada durur.
            Files.createLink(target,partial);Files.delete(partial);
            return new Descriptor(target,output.count,HexFormat.of().formatHex(output.digest.digest()));
        } finally {Files.deleteIfExists(partial);}
    }
    /**
     * Açık betiği yalnız çağıranın verdiği Writer'a akış halinde üreten bileşeni tanımlar.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    @FunctionalInterface interface Content {void write(Writer output)throws IOException;}
    /**
     * Yayımlanan açık dosyanın konumunu, UTF-8 bayt sayısını ve özetini veri değerleri olmadan taşır.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    record Descriptor(Path path,long byteCount,String sha256){}
    /**
     * Kodlanmış bayt sınırını yazmadan önce uygular ve aynı akışın SHA-256 özetini hesaplar.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    private static final class BoundOutput extends OutputStream {
        private final OutputStream output;private final long maximum;private final MessageDigest digest;private long count;
        BoundOutput(OutputStream output,long maximum) {
            this.output=output;this.maximum=maximum;
            try{digest=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException failure){throw new IllegalStateException("SHA-256 bulunamadı.",failure);}
        }
        @Override public void write(int value)throws IOException {write(new byte[]{(byte)value},0,1);}
        @Override public void write(byte[] bytes,int offset,int length)throws IOException {
            Objects.checkFromIndexSize(offset,length,bytes.length);if(length>maximum-count)throw new IOException("SQL UTF-8 dosya sınırı aşıldı.");
            output.write(bytes,offset,length);digest.update(bytes,offset,length);count+=length;
        }
    }
}
