package datatransfer.archive;

import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;

/**
 * Doğrulama sırasında ve sonrasında şifreli parçaları aynı imzalı özetlere göre sınırlı bellekte açar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class PackagePayload implements AutoCloseable {
    private final FramedArchive archive;private final PackageManifest manifest;private KeyProvider keys;
    private final JoseCodec crypto=new JoseCodec();private boolean closed;
    PackagePayload(FramedArchive archive,PackageManifest manifest,KeyProvider keys){this.archive=archive;this.manifest=manifest;this.keys=keys;}
    byte[] chunk(ChunkDescriptor descriptor)throws IOException {
        try {
            check();byte[] encrypted=archive.readChunk(descriptor.sequence());if(!PackageDigests.sha256(encrypted).equals(descriptor.sha256()))throw invalid();
            byte[] plain=crypto.decrypt(ascii(encrypted),new CryptoContext(manifest.packageId(),descriptor.sequence(),descriptor.kind()),keys,manifest.profile().limits().chunkBytes());
            if(plain.length!=descriptor.plainBytes())throw invalid();check();return plain;
        } catch(IOException|RuntimeException error){invalidate();throw invalid();}
    }
    InputStream lob(List<ChunkDescriptor> chunks)throws IOException{check();return new ChunkInput(chunks);}
    String fileHash()throws IOException{try{check();String hash=PackageDigests.sha256(archive.path());check();return hash;}catch(IOException error){invalidate();throw invalid();}}
    void check()throws IOException{if(closed)throw invalid();try{archive.checkUnchanged();}catch(IOException error){invalidate();throw invalid();}}
    boolean isOpen(){return !closed;}
    @Override public void close()throws IOException{closed=true;keys=null;archive.close();}
    private void invalidate(){try{close();}catch(IOException ignored){}}
    static String ascii(byte[] bytes)throws IOException{for(byte value:bytes)if(value<32||value>126)throw invalid();return new String(bytes,StandardCharsets.US_ASCII);}
    static IOException invalid(){return new IOException("Paket içeriği doğrulanamadı veya doğrulamadan sonra değişti.");}
    /**
     * Bir LOB'un şifreli parçalarını sırayla açar ve her parçada yeniden özet ve GCM kontrolü yapar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private final class ChunkInput extends InputStream {
        private final List<ChunkDescriptor> chunks;private byte[] buffer=new byte[0];private int next,offset;private boolean streamClosed;
        ChunkInput(List<ChunkDescriptor> chunks){this.chunks=List.copyOf(chunks);}
        private boolean ready()throws IOException {
            if(streamClosed)throw invalid();check();
            while(offset==buffer.length){if(next==chunks.size())return false;buffer=chunk(chunks.get(next++));offset=0;}return true;
        }
        @Override public int read()throws IOException{return ready()?buffer[offset++]&255:-1;}
        @Override public int read(byte[] bytes,int start,int length)throws IOException {
            Objects.checkFromIndexSize(start,length,bytes.length);if(length==0){if(streamClosed)throw invalid();check();return 0;}
            if(!ready())return -1;int count=Math.min(length,buffer.length-offset);System.arraycopy(buffer,offset,bytes,start,count);offset+=count;return count;
        }
        @Override public void close(){streamClosed=true;buffer=new byte[0];}
    }
}
