package datatransfer.archive;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;

/**
 * Oracle Data Transfer önizleme, karar ve plan belgelerini imzalı şifreli parçalar halinde saklar.
 * Paket kapsayıcısını kullanır ancak ayrı belge manifesti nedeniyle veri paketi olarak kabul edilmez.
 * Açık geçici dosya üretmez. Bütün parçalar doğrulanmadan belge akışı vermez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OperatorDocumentStore {
    private static final int CHUNK_BYTES=4*1024*1024;
    private static final long MAX_BYTES=1024L*1024*1024;
    private final JoseCodec crypto=new JoseCodec();
    private final JsonMapper json=JsonMapper.builder(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8).maxStringLength(128).maxNumberLength(16).build()).build())
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
            DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
            DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES,DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    /** Yeni dosyada yalnız tamamlanmış belgeyi yayınlar. Üretici hatası mevcut çıktıyı değiştirmez. */
    public Descriptor write(Kind kind,DocumentWriter source,long maximum,RecipientKey recipient,SigningKey signer,Path output)throws IOException {
        Path partial=null;boolean created=false;
        try {
            limit(maximum);Objects.requireNonNull(kind);Objects.requireNonNull(source);
            if(recipient.key().getModulus().equals(signer.key().getModulus()))throw invalid();
            Path target=output.toAbsolutePath().normalize();if(Files.exists(target,LinkOption.NOFOLLOW_LINKS))throw invalid();
            UUID id=UUID.randomUUID();partial=target.resolveSibling("."+target.getFileName()+"."+id+".partial");long bytes;
            try(var archive=FramedArchive.create(partial,id)) {
                created=true;var stream=new ChunkOutput(archive,id,recipient,maximum);source.write(stream);stream.finish();bytes=stream.total;
                var manifest=new Manifest(1,"ODT-OPERATOR",id,kind,bytes,stream.parts);
                String signed=crypto.sign(json.writeValueAsBytes(manifest),id,signer);
                archive.finish(crypto.encrypt(signed.getBytes(StandardCharsets.US_ASCII),new CryptoContext(id,-1,"MANIFEST"),recipient,12*1024*1024).getBytes(StandardCharsets.US_ASCII));
            }
            String hash=PackageDigests.sha256(partial);Files.move(partial,target);return new Descriptor(id,kind,bytes,hash);
        }catch(IOException|RuntimeException failure){throw invalid();}
        finally{if(created&&partial!=null)Files.deleteIfExists(partial);}
    }

    /** İmza, belge türü, boyut ve bütün şifreli parçaları kontrol eder. Anahtar kaynağını çağıran açık tutmalıdır. */
    public VerifiedDocument open(Path path,Kind expected,KeyProvider keys,long maximum)throws IOException {
        FramedArchive archive=null;
        try {
            limit(maximum);Objects.requireNonNull(expected);Objects.requireNonNull(keys);archive=FramedArchive.open(path);var id=archive.packageId();
            String signed=PackagePayload.ascii(crypto.decrypt(PackagePayload.ascii(archive.readManifest()),new CryptoContext(id,-1,"MANIFEST"),keys,12*1024*1024));
            byte[] plain=crypto.verify(signed,id,keys);
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(plain)).toString();
            var manifest=json.readValue(text,Manifest.class);
            if(manifest.formatVersion()!=1||!manifest.documentType().equals("ODT-OPERATOR")||!manifest.documentId().equals(id)||manifest.kind()!=expected
                ||manifest.byteCount()<0||manifest.byteCount()>maximum||manifest.parts().size()!=archive.chunkCount())throw invalid();
            long sum=0;int sequence=0;
            for(var part:manifest.parts()) {
                if(part.sequence()!=sequence++||part.plainBytes()<1||part.plainBytes()>CHUNK_BYTES||!part.sha256().matches("[0-9a-f]{64}"))throw invalid();
                sum+=part.plainBytes();if(sum>maximum)throw invalid();
            }
            if(sum!=manifest.byteCount())throw invalid();
            var result=new VerifiedDocument(archive,manifest,keys);
            for(var part:manifest.parts())result.chunk(part);
            result.hash=PackageDigests.sha256(archive.path());archive.checkUnchanged();return result;
        }catch(IOException|RuntimeException failure){if(archive!=null)try{archive.close();}catch(IOException ignored){}throw invalid();}
    }
    private static void limit(long maximum)throws IOException {if(maximum<1||maximum>MAX_BYTES)throw invalid();}
    private static IOException invalid(){return new IOException("Şifreli operatör belgesi yazılamadı veya bütünüyle doğrulanamadı.");}

    /**
     * Birbirinin yerine kullanılamayan operatör belge amaçlarını tanımlar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public enum Kind { PREVIEW, DECISIONS, PLAN }
    /**
     * Açık içeriği yalnız verilen sınırlı şifreleme akışına üreten bileşenin sınırını tanımlar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    @FunctionalInterface public interface DocumentWriter {void write(OutputStream output)throws IOException;}
    /**
     * Yayınlanan belgenin veri içermeyen kimliğini, amacını, byte sayısını ve dosya özetini verir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public record Descriptor(UUID documentId,Kind kind,long byteCount,String sha256){}
    /**
     * Operatör belgesinin amacını ve sıralı şifreli içerik özetlerini imzalanacak manifestte tutar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Manifest(int formatVersion,String documentType,UUID documentId,Kind kind,long byteCount,List<Part> parts) {
        private Manifest {parts=List.copyOf(parts);}
    }
    /**
     * Bir şifreli belge parçasını sırasına, açılmış boyutuna ve şifreli içerik özetine bağlar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Part(int sequence,int plainBytes,String sha256){}

    /**
     * Üretici baytlarını dört MiB tamponla şifreler. Bir yazım hatasından sonra yayınlamayı engeller.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private final class ChunkOutput extends OutputStream {
        private final FramedArchive.Writer archive;private final UUID id;private final RecipientKey recipient;private final long maximum;
        private final byte[] buffer=new byte[CHUNK_BYTES];private final List<Part> parts=new ArrayList<>();
        private int used;private long total;private boolean finished,failed;
        ChunkOutput(FramedArchive.Writer archive,UUID id,RecipientKey recipient,long maximum){this.archive=archive;this.id=id;this.recipient=recipient;this.maximum=maximum;}
        @Override public void write(int value)throws IOException {write(new byte[]{(byte)value},0,1);}
        @Override public void write(byte[] bytes,int offset,int length)throws IOException {
            try {
                Objects.checkFromIndexSize(offset,length,bytes.length);if(finished||failed||length>maximum-total)throw invalid();
                int remaining=length;
                while(remaining>0){int count=Math.min(remaining,buffer.length-used);System.arraycopy(bytes,offset,buffer,used,count);used+=count;offset+=count;remaining-=count;total+=count;if(used==buffer.length)flushChunk();}
            }catch(IOException|RuntimeException failure){failed=true;throw invalid();}
        }
        private void flushChunk()throws IOException {
            if(used==0)return;int sequence=parts.size();
            byte[] encrypted=crypto.encrypt(Arrays.copyOf(buffer,used),new CryptoContext(id,sequence,"ROWS"),recipient,CHUNK_BYTES).getBytes(StandardCharsets.US_ASCII);
            archive.chunk(encrypted);parts.add(new Part(sequence,used,PackageDigests.sha256(encrypted)));Arrays.fill(buffer,0,used,(byte)0);used=0;
        }
        void finish()throws IOException {if(failed)throw invalid();if(!finished)try{flushChunk();finished=true;}catch(IOException|RuntimeException failure){failed=true;throw invalid();}}
        @Override public void close()throws IOException {finish();}
    }

    /**
     * Tam doğrulanmış belgeyi gerektiğinde yeniden şifre çözerek okutur ve sonraki değişikliği reddeder.
     * Kapatma bütün bağlı akışların sonraki okumalarını durdurur. Açık dosya veya anahtar dışa aktarmaz.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public static final class VerifiedDocument implements AutoCloseable {
        private final FramedArchive archive;private final Manifest manifest;private KeyProvider keys;private String hash;private boolean closed;
        private VerifiedDocument(FramedArchive archive,Manifest manifest,KeyProvider keys){this.archive=archive;this.manifest=manifest;this.keys=keys;}
        /** İmzalı belge kimliğini verir. */ public UUID documentId(){return manifest.documentId();}
        /** İmzalı toplam açık byte sayısını verir. */ public long byteCount(){return manifest.byteCount();}
        /** İlk tam doğrulamada ölçülen şifreli dosya özetini verir. */ public String sha256(){return hash;}
        /** Bütün dosya özetini yeniden hesaplar. Başarısızlık belgeyi tekrar okunamaz yapar. */
        public void verifyUnchanged()throws IOException {
            try {check();if(!hash.equals(PackageDigests.sha256(archive.path())))throw invalid();check();}
            catch(IOException|RuntimeException failure){invalidate();throw invalid();}
        }
        /** Önce tüm dosyanın aynı kaldığını kontrol eder, sonra bağımsız sıralı okuma akışı açar. */
        public InputStream openStream()throws IOException {verifyUnchanged();return new DocumentInput();}
        private void check()throws IOException {if(closed)throw invalid();archive.checkUnchanged();}
        private byte[] chunk(Part part)throws IOException {
            try {
                check();byte[] encoded=archive.readChunk(part.sequence());if(!PackageDigests.sha256(encoded).equals(part.sha256()))throw invalid();
                byte[] plain=new JoseCodec().decrypt(PackagePayload.ascii(encoded),new CryptoContext(manifest.documentId(),part.sequence(),"ROWS"),keys,CHUNK_BYTES);
                if(plain.length!=part.plainBytes())throw invalid();check();return plain;
            }catch(IOException|RuntimeException failure){invalidate();throw invalid();}
        }
        private void invalidate(){try{close();}catch(IOException ignored){}}
        /** Dosyayı kapatır ve anahtar kaynağı referansını bırakır. Kaynağın kendisini kapatmaz. */
        @Override public void close()throws IOException {if(!closed){closed=true;keys=null;archive.close();}}
        @Override public String toString(){return "VerifiedDocument[id="+manifest.documentId()+", kind="+manifest.kind()+"]";}
        /**
         * Belgeyi bir seferde yalnız bir açılmış parçayı tutarak okur ve üst belge kapanınca durur.
         * Date: 2026-11-14
         * @author Mehmet KARACAN
         */
        private final class DocumentInput extends InputStream {
            private byte[] buffer=new byte[0];private int next,offset;private boolean streamClosed;
            private boolean ready()throws IOException {
                if(streamClosed)throw invalid();check();
                while(offset==buffer.length){if(next==manifest.parts().size())return false;Arrays.fill(buffer,(byte)0);buffer=chunk(manifest.parts().get(next++));offset=0;}return true;
            }
            @Override public int read()throws IOException {return ready()?buffer[offset++]&255:-1;}
            @Override public int read(byte[] bytes,int start,int length)throws IOException {
                Objects.checkFromIndexSize(start,length,bytes.length);if(length==0){if(streamClosed)throw invalid();check();return 0;}
                if(!ready())return -1;int count=Math.min(length,buffer.length-offset);System.arraycopy(buffer,offset,bytes,start,count);offset+=count;return count;
            }
            @Override public void close(){streamClosed=true;Arrays.fill(buffer,(byte)0);buffer=new byte[0];}
        }
    }
}
