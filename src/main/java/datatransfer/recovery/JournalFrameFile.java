package datatransfer.recovery;

import datatransfer.archive.KeyProvider;
import datatransfer.archive.RecipientKey;
import datatransfer.archive.SigningKey;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Oracle Data Transfer günlük çerçevelerini yalnız yeni dosyaya, kilit altında ve kalıcı yazım isteğiyle ekler.
 * Her çerçeve öncekinin özetine bağlıdır. Geçerli son çerçevelerin bütünüyle silinmesini tek başına saptayamaz.
 * Olayların anlamını veya commit sonucunu yorumlamaz. Dosya sistemi ve donanımın kalıcılık sınırları geçerlidir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class JournalFrameFile implements AutoCloseable {
    private static final byte[] MAGIC="ODTJ0001".getBytes(StandardCharsets.US_ASCII);
    private static final long MAX_FILE_BYTES=8L*1024*1024*1024;
    private static final long MAX_FRAMES=1_000_000;
    private static final String FIRST_HASH="0".repeat(64);
    private final FileChannel channel;
    private final FileLock lock;
    private final UUID runId;
    private final RecipientKey recipient;
    private final SigningKey signer;
    private final JournalCrypto crypto=new JournalCrypto();
    private long sequence;
    private long offset=24;
    private String previousHash=FIRST_HASH;
    private boolean closed;
    private boolean failed;

    private JournalFrameFile(FileChannel channel,FileLock lock,UUID runId,RecipientKey recipient,SigningKey signer) {
        this.channel=channel;this.lock=lock;this.runId=runId;this.recipient=recipient;this.signer=signer;
    }

    /** Var olan dosyayı değiştirmez. Başarısız oluşturmanın kısmi dosyasını belirsizlik kanıtı olarak bırakır. */
    static JournalFrameFile create(Path path,UUID runId,RecipientKey recipient,SigningKey signer)throws IOException {
        if(path==null||runId==null||recipient==null||signer==null||recipient.key().getModulus().equals(signer.key().getModulus()))throw invalid();
        FileChannel channel=null;
        try {
            channel=FileChannel.open(path.toAbsolutePath().normalize(),StandardOpenOption.CREATE_NEW,StandardOpenOption.READ,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
            var lock=channel.tryLock();if(lock==null)throw invalid();
            var header=ByteBuffer.allocate(24).put(MAGIC).putLong(runId.getMostSignificantBits()).putLong(runId.getLeastSignificantBits());header.flip();
            writeFully(channel,header);channel.force(true);
            return new JournalFrameFile(channel,lock,runId,recipient,signer);
        } catch(IOException|RuntimeException error) {
            if(channel!=null)try{channel.close();}catch(IOException ignored){}
            throw invalid();
        }
    }

    /** Tam çerçeve force(true) ile yazılmadan alındı vermez. Her hata bu yazıcıyı yeniden kullanıma kapatır. */
    synchronized Receipt appendDurable(byte[] plain)throws IOException {
        try {
            if(closed||failed||!lock.isValid()||sequence>=MAX_FRAMES||channel.position()!=offset||channel.size()!=offset)throw invalid();
            var context=new JournalContext(runId,sequence,previousHash);
            byte[] encrypted=crypto.seal(plain,context,recipient,signer).getBytes(StandardCharsets.US_ASCII);
            long next=offset+4L+encrypted.length;if(next>MAX_FILE_BYTES)throw invalid();
            var length=ByteBuffer.allocate(4).putInt(encrypted.length);length.flip();
            writeFully(channel,length);writeFully(channel,ByteBuffer.wrap(encrypted));channel.force(true);
            String hash=hash(encrypted);var receipt=new Receipt(sequence,hash);
            sequence++;offset=next;previousHash=hash;return receipt;
        } catch(IOException|RuntimeException error) {failed=true;throw invalid();}
    }

    /**
     * Yazıcısı kapanmış dosyayı salt okunur ve kilitli tarar. Tüketiciye yalnız doğrulanmış çerçeveler gider.
     * Sonraki çerçeve bozuk olabilir. Çağıran tam tarama bitmeden uygulama veya kurtarma kararı vermemelidir.
     */
    static ScanResult scan(Path path,KeyProvider keys,FrameConsumer consumer)throws IOException {
        if(path==null||keys==null||consumer==null)throw invalid();
        try(var channel=FileChannel.open(path.toAbsolutePath().normalize(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS);
            var lock=channel.tryLock(0,Long.MAX_VALUE,true)) {
            if(lock==null||!lock.isValid())throw invalid();long size=channel.size();if(size<24||size>MAX_FILE_BYTES)throw invalid();
            var header=ByteBuffer.allocate(24);readFully(channel,header);header.flip();var magic=new byte[8];header.get(magic);
            if(!Arrays.equals(magic,MAGIC))throw invalid();var runId=new UUID(header.getLong(),header.getLong());
            long sequence=0;String previous=FIRST_HASH;var crypto=new JournalCrypto();
            while(channel.position()<size) {
                if(sequence>=MAX_FRAMES)throw invalid();var length=ByteBuffer.allocate(4);readFully(channel,length);length.flip();int count=length.getInt();
                if(count<=0||count>JournalCrypto.MAX_COMPACT_BYTES||count>size-channel.position())throw invalid();
                var buffer=ByteBuffer.allocate(count);readFully(channel,buffer);byte[] encrypted=buffer.array();
                for(byte value:encrypted)if(value<0)throw invalid();
                var context=new JournalContext(runId,sequence,previous);
                byte[] plain=crypto.open(new String(encrypted,StandardCharsets.US_ASCII),context,keys);
                consumer.accept(context,plain);previous=hash(encrypted);sequence++;
            }
            if(channel.size()!=size)throw invalid();return new ScanResult(runId,sequence,previous);
        } catch(IOException|RuntimeException error){throw invalid();}
    }

    /** Kilidi ve kanalı kapatır. Commit veya olay ekleme işlemi yapmaz. */
    @Override public synchronized void close()throws IOException {
        if(closed)return;closed=true;
        try {channel.close();}catch(IOException error){throw invalid();}
    }
    private static void writeFully(FileChannel channel,ByteBuffer data)throws IOException {
        while(data.hasRemaining())if(channel.write(data)<=0)throw invalid();
    }
    private static void readFully(FileChannel channel,ByteBuffer data)throws IOException {
        while(data.hasRemaining())if(channel.read(data)<=0)throw invalid();
    }
    private static String hash(byte[] bytes) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException error){throw new IllegalStateException("SHA-256 kullanılamıyor.");}
    }
    private static IOException invalid(){return new IOException("Şifreli işlem günlüğü dosyası yazılamadı veya doğrulanamadı.");}

    /**
     * Kalıcı yazım isteği tamamlanan çerçevenin sıra ve şifreli içerik özetini taşır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record Receipt(long sequence,String frameHash){}

    /**
     * Tam taramanın sonucunu taşır. Son çerçeve özeti dış bir sabitleme kaydı olmadan eksiksizlik kanıtı değildir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record ScanResult(UUID runId,long frameCount,String lastHash){}

    /**
     * Doğrulanmış çerçeveyi üst katmanın olay okuyucusuna aktarır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    @FunctionalInterface interface FrameConsumer {
        void accept(JournalContext context,byte[] payload)throws IOException;
    }
}
