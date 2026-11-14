package datatransfer.archive;

import datatransfer.codec.*;
import datatransfer.model.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * NDJSON kayıtlarını ve LOB akışlarını bellek sınırı içinde bağımsız şifreli parçalara böler.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class EncryptedPayloadWriter implements RowSink,LobSink {
    private final FramedArchive.Writer archive;private final UUID id;private final RecipientKey recipient;private final TransferLimits limits;
    private final JoseCodec crypto=new JoseCodec();private final ByteArrayOutputStream rows=new ByteArrayOutputStream();
    private final List<ChunkDescriptor> chunks=new ArrayList<>();private final Map<TableId,Long> counts=new LinkedHashMap<>();
    private int rowPart;private long rowCount,byteCount,lobCount;private LobOutput active;private boolean failed,finished;
    EncryptedPayloadWriter(FramedArchive.Writer archive,UUID id,RecipientKey recipient,Profile profile){
        this.archive=archive;this.id=id;this.recipient=recipient;this.limits=profile.limits();profile.tables().forEach(table->counts.put(table.table(),0L));
    }
    @Override public void accept(RowEnvelope row,byte[] ndjson)throws IOException {
        available();if(active!=null||ndjson==null||ndjson.length==0||ndjson.length>limits.maxRowBytes()||rowCount>=limits.maxRows()||!counts.containsKey(row.id().table()))throw fail();
        if(ndjson.length>limits.chunkBytes()-rows.size())flushRows();rows.write(ndjson);counts.compute(row.id().table(),(table,count)->count+1);rowCount++;
    }
    @Override public LobWrite begin(OracleType type)throws IOException {
        available();if(active!=null||!Set.of(OracleType.BLOB,OracleType.CLOB,OracleType.NCLOB).contains(type))throw fail();
        flushRows();active=new LobOutput();return active;
    }
    List<ChunkDescriptor> finish(PayloadSummary summary)throws IOException {
        available();if(active!=null)throw fail();flushRows();
        if(summary.rowCount()!=rowCount||summary.byteCount()!=byteCount||summary.lobCount()!=lobCount)throw fail();finished=true;return List.copyOf(chunks);
    }
    List<TableCount> tableCounts(){return counts.entrySet().stream().map(entry->new TableCount(entry.getKey(),entry.getValue())).toList();}
    private void flushRows()throws IOException{if(rows.size()>0){chunk("ROWS","rows",rowPart++,rows.toByteArray());rows.reset();}}
    private void chunk(String kind,String content,int part,byte[] plain)throws IOException {
        available();if(plain.length>limits.chunkBytes()||plain.length>limits.maxUncompressedBytes()-byteCount||chunks.size()>=8191)throw fail();
        try {
            int sequence=chunks.size();byte[] cipher=crypto.encrypt(plain,new CryptoContext(id,sequence,kind),recipient,limits.chunkBytes()).getBytes(StandardCharsets.US_ASCII);
            archive.chunk(cipher);chunks.add(new ChunkDescriptor(sequence,kind,content,part,plain.length,PackageDigests.sha256(cipher)));byteCount+=plain.length;
        } catch(IOException error){throw fail();}
    }
    private void available()throws IOException{if(failed||finished)throw fail();}
    private IOException fail(){failed=true;return new IOException("Şifreli payload yazımı tamamlanamadı veya sınır aşıldı.");}
    /**
     * Tek LOB'u sabit parçalara böler ve kapalı akış başarıyla mühürlenmeden referans vermez.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private final class LobOutput implements LobWrite {
        private final String contentId=UUID.randomUUID().toString();private final ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        private int part;private long bytes;private boolean closed,sealed;
        private final OutputStream output=new OutputStream(){
            @Override public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
            @Override public void write(byte[] data,int offset,int count)throws IOException {
                Objects.checkFromIndexSize(offset,count,data.length);available();if(closed||count>limits.maxLobBytes()-bytes)throw fail();bytes+=count;
                while(count>0){int n=Math.min(count,limits.chunkBytes()-buffer.size());buffer.write(data,offset,n);offset+=n;count-=n;if(buffer.size()==limits.chunkBytes())emit();}
            }
            @Override public void close()throws IOException{if(closed)return;try{if(buffer.size()>0||part==0)emit();}finally{closed=true;}}
        };
        private void emit()throws IOException{chunk("LOB",contentId,part++,buffer.toByteArray());buffer.reset();}
        @Override public OutputStream output()throws IOException{available();if(sealed)throw fail();return output;}
        @Override public String finish()throws IOException{available();if(!closed||sealed||active!=this)throw fail();sealed=true;active=null;lobCount++;return contentId;}
        @Override public void close(){if(!sealed){failed=true;active=null;buffer.reset();}}
    }
}
