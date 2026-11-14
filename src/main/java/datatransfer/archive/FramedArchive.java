package datatransfer.archive;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.channels.FileChannel;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Oracle Data Transfer şifreli çerçevelerini dosya yolu içermeyen sınırlı kapsayıcıda okur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class FramedArchive implements AutoCloseable {
    private static final byte[] HEADER="ODTP0001".getBytes(StandardCharsets.US_ASCII),FOOTER="ODTPEND1".getBytes(StandardCharsets.US_ASCII);
    private static final long MAX_FILE=2L*1024*1024*1024;
    private static final int MAX_CHUNK=6*1024*1024,MAX_MANIFEST=17*1024*1024;
    private final Path path;
    private final FileChannel channel;
    private final BasicFileAttributes attributes;
    private final List<Frame> chunks=new ArrayList<>();
    private UUID id;
    private Frame manifest;
    private boolean closed;
    private FramedArchive(Path path,FileChannel channel,BasicFileAttributes attributes){this.path=path;this.channel=channel;this.attributes=attributes;}
    static FramedArchive open(Path path)throws IOException {
        FileChannel channel=null;
        try {
            Path resolved=path.toRealPath();var attributes=Files.readAttributes(resolved,BasicFileAttributes.class);
            if(!attributes.isRegularFile()||attributes.size()<49||attributes.size()>MAX_FILE)throw invalid();
            channel=FileChannel.open(resolved,StandardOpenOption.READ);var result=new FramedArchive(resolved,channel,attributes);result.inspect();return result;
        } catch(IOException|RuntimeException error){if(channel!=null)try{channel.close();}catch(IOException ignored){}throw invalid();}
    }
    static Writer create(Path path,UUID packageId)throws IOException {
        if(packageId==null)throw invalid();var channel=FileChannel.open(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
        try {
            var header=ByteBuffer.allocate(24).put(HEADER).putLong(packageId.getMostSignificantBits()).putLong(packageId.getLeastSignificantBits());header.flip();write(channel,header);
            return new Writer(channel);
        } catch(IOException error){channel.close();throw invalid();}
    }
    UUID packageId(){return id;}
    Path path(){return path;}
    int chunkCount(){return chunks.size();}
    byte[] readChunk(int index)throws IOException{if(index<0||index>=chunks.size())throw invalid();return read(chunks.get(index));}
    byte[] readManifest()throws IOException{return read(manifest);}
    void checkUnchanged()throws IOException {
        if(closed)throw invalid();var current=Files.readAttributes(path,BasicFileAttributes.class);
        if(!current.isRegularFile()||current.size()!=attributes.size()||channel.size()!=attributes.size()
            ||!current.lastModifiedTime().equals(attributes.lastModifiedTime())||!Objects.equals(current.fileKey(),attributes.fileKey()))throw invalid();
    }
    @Override public void close()throws IOException{closed=true;channel.close();}
    private void inspect()throws IOException {
        checkUnchanged();var header=at(0,24);var magic=new byte[8];header.get(magic);if(!Arrays.equals(magic,HEADER))throw invalid();id=new UUID(header.getLong(),header.getLong());
        long size=attributes.size();var footer=at(size-20,20);footer.get(magic);if(!Arrays.equals(magic,FOOTER))throw invalid();
        long manifestOffset=footer.getLong();int count=footer.getInt();if(count<0||count>8191||manifestOffset<24||manifestOffset>size-25)throw invalid();
        long offset=24;
        for(int i=0;i<count;i++){var frame=frame(offset,MAX_CHUNK,manifestOffset);chunks.add(frame);offset=frame.offset()+frame.length();}
        if(offset!=manifestOffset)throw invalid();manifest=frame(offset,MAX_MANIFEST,size-20);
        if(manifest.offset()+manifest.length()!=size-20)throw invalid();checkUnchanged();
    }
    private Frame frame(long offset,int maximum,long end)throws IOException {
        if(offset<24||offset+4>end)throw invalid();int length=at(offset,4).getInt();
        if(length<1||length>maximum||offset+4+length>end)throw invalid();return new Frame(offset+4,length);
    }
    private byte[] read(Frame frame)throws IOException {
        checkUnchanged();byte[] result=at(frame.offset(),frame.length()).array();checkUnchanged();return result;
    }
    private ByteBuffer at(long offset,int length)throws IOException {
        var buffer=ByteBuffer.allocate(length);while(buffer.hasRemaining()){int read=channel.read(buffer,offset+buffer.position());if(read<=0)throw invalid();}buffer.flip();return buffer;
    }
    private static void write(FileChannel channel,ByteBuffer buffer)throws IOException{while(buffer.hasRemaining())if(channel.write(buffer)<=0)throw invalid();}
    private static IOException invalid(){return new IOException("Paket kapsayıcısı eksik, değişmiş veya boyut sınırının dışında.");}
    /**
     * Doğrulanmış şifreli çerçevenin dosya içindeki sınırlarını tutar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Frame(long offset,int length){}
    /**
     * Şifreli parçaları yeni dosyaya yazar ve yalnız manifest sonrasında kalıcı footer oluşturur.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    static final class Writer implements AutoCloseable {
        private final FileChannel channel;private int count;private boolean finished,closed,failed;
        private Writer(FileChannel channel){this.channel=channel;}
        void chunk(byte[] bytes)throws IOException {
            requireWritable();try{if(count>=8191)throw invalid();frame(bytes,MAX_CHUNK);count++;}catch(IOException error){failed=true;throw invalid();}
        }
        void finish(byte[] manifest)throws IOException {
            requireWritable();try {
                long offset=channel.position();frame(manifest,MAX_MANIFEST);var footer=ByteBuffer.allocate(20).put(FOOTER).putLong(offset).putInt(count);footer.flip();write(channel,footer);
                channel.force(true);finished=true;
            } catch(IOException error){failed=true;throw invalid();}
        }
        private void frame(byte[] bytes,int maximum)throws IOException {
            if(bytes==null||bytes.length<1||bytes.length>maximum||channel.position()+bytes.length+24>MAX_FILE)throw invalid();
            var prefix=ByteBuffer.allocate(4).putInt(bytes.length);prefix.flip();write(channel,prefix);write(channel,ByteBuffer.wrap(bytes));
        }
        private void requireWritable()throws IOException{if(closed||finished||failed)throw invalid();}
        @Override public void close()throws IOException{closed=true;channel.close();}
    }
}
