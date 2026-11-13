package datatransfer.codec;

import datatransfer.model.*;
import java.io.*;
import java.sql.*;
import java.nio.charset.*;
import java.security.*;
import java.util.*;

/**
 * Oracle Data Transfer LOB içeriğini sınırlı akışlarla kodlar ve geçici JDBC locator'a geri yükler.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class LobCodec {
    /** İkili içeriği en fazla belirtilen bayt sınırıyla depoya yazar. */
    public LobReference encodeBinary(InputStream input,long maxBytes,LobSink sink) throws IOException {
        checkLimit(maxBytes);
        try(var write=sink.begin(OracleType.BLOB)) {
            var output=new LimitedOutput(write.output(),maxBytes);
            try(output){input.transferTo(output);}
            return new LobReference(write.finish(),output.count,-1,output.hash());
        }
    }
    /** Metni katı UTF-8 olarak depoya yazar. Sınır kodlanmış baytlar içindir. */
    public LobReference encodeText(Reader input,OracleType type,long maxBytes,LobSink sink) throws IOException {
        checkLimit(maxBytes);
        if(type!=OracleType.CLOB&&type!=OracleType.NCLOB)throw new IllegalArgumentException("Metin LOB tipi gereklidir.");
        try(var write=sink.begin(type)) {
            var output=new LimitedOutput(write.output(),maxBytes);long characters;
            try(var writer=new OutputStreamWriter(output,StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT))) {
                characters=copyText(input,writer);
            }
            return new LobReference(write.finish(),output.count,characters,output.hash());
        }
    }
    /** İçeriği doğrulayarak aynı bağlantıda geçici JDBC LOB oluşturur. BindValue kapatılınca locator serbest kalır. */
    public BindValue decode(EncodedValue value,Connection connection,LobSource source,long maxBytes) throws IOException,SQLException {
        checkLimit(maxBytes);
        if(!Set.of(OracleType.BLOB,OracleType.CLOB,OracleType.NCLOB).contains(value.type()))throw new IllegalArgumentException("LOB tipi gereklidir.");
        var reference=value.lob();if(reference==null)return new BindValue(value.type(),null);
        if(reference.byteLength()>maxBytes)throw new IllegalArgumentException("LOB boyutu profil sınırını aşıyor.");
        Blob blob=null;Clob clob=null;
        try {
            if(value.type()==OracleType.BLOB)blob=connection.createBlob();
            else clob=value.type()==OracleType.NCLOB?connection.createNClob():connection.createClob();
            var input=new LimitedInput(source.open(reference),reference.byteLength());long characters=-1;
            try(input) {
                if(blob!=null)try(var output=blob.setBinaryStream(1)){input.transferTo(output);}
                else try(var reader=new InputStreamReader(input,StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT));
                    var writer=clob.setCharacterStream(1)){characters=copyText(reader,writer);}
            }
            if(input.count!=reference.byteLength()||characters!=reference.characterLength()||!input.hash().equals(reference.sha256()))
                throw new IOException("LOB içeriği referans boyutu veya özetiyle uyuşmuyor.");
            if(clob!=null)verifyTemporaryText(clob,reference);
            return new BindValue(value.type(),blob!=null?blob:clob);
        } catch(IOException|SQLException|RuntimeException|Error error) {
            try { if(blob!=null)blob.free();if(clob!=null)clob.free(); } catch(SQLException cleanup){error.addSuppressed(cleanup);}
            throw error;
        }
    }

    // Sürücü veya hedef karakter kümesi yazım sırasında değiştirdiyse geçici LOB bağlanmadan reddedilir.
    private void verifyTemporaryText(Clob clob,LobReference reference)throws SQLException,IOException {
        var output=new LimitedOutput(OutputStream.nullOutputStream(),reference.byteLength());long characters;
        try(var reader=clob.getCharacterStream();var writer=new OutputStreamWriter(output,StandardCharsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT))) {
            characters=copyText(reader,writer);
        }
        if(output.count!=reference.byteLength()||characters!=reference.characterLength()||!output.hash().equals(reference.sha256()))
            throw new IOException("Geçici LOB metni hedefte kayıpsız saklanamadı.");
    }

    private static long copyText(Reader input,Writer output)throws IOException {
        char[] buffer=new char[8192];long count=0;int read;
        while((read=input.read(buffer))!=-1){output.write(buffer,0,read);count+=read;}
        return count;
    }
    private static void checkLimit(long limit){if(limit<0||limit>TransferLimits.defaults().maxLobBytes())throw new IllegalArgumentException("LOB sınırı geçersiz.");}
    private static MessageDigest digest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException error){throw new IllegalStateException(error);}}

    /**
     * Yazılan baytları sınırdan geçirir ve başarılı yazımların özetini hesaplar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class LimitedOutput extends OutputStream {
        private final OutputStream output;private final long limit;private final MessageDigest digest=digest();long count;
        LimitedOutput(OutputStream output,long limit){this.output=output;this.limit=limit;}
        @Override public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
        @Override public void write(byte[] bytes,int offset,int length)throws IOException {
            Objects.checkFromIndexSize(offset,length,bytes.length);
            if(length>limit-count)throw new IOException("LOB bayt sınırı aşıldı.");
            output.write(bytes,offset,length);digest.update(bytes,offset,length);count+=length;
        }
        @Override public void flush()throws IOException{output.flush();}
        @Override public void close()throws IOException{output.close();}
        String hash(){return HexFormat.of().formatHex(digest.digest());}
    }
    /**
     * Paket LOB akışının referanstan uzun olmasını engeller ve okunan içeriğin özetini hesaplar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class LimitedInput extends FilterInputStream {
        private final long limit;private final MessageDigest digest=digest();long count;
        LimitedInput(InputStream input,long limit){super(input);this.limit=limit;}
        @Override public int read()throws IOException {
            int value=in.read();if(value==-1)return -1;
            if(count>=limit)throw new IOException("LOB referans boyutunu aşıyor.");
            digest.update((byte)value);count++;return value;
        }
        @Override public int read(byte[] bytes,int offset,int length)throws IOException {
            int read=in.read(bytes,offset,length);if(read==-1)return -1;
            if(read>limit-count)throw new IOException("LOB referans boyutunu aşıyor.");
            digest.update(bytes,offset,read);count+=read;return read;
        }
        String hash(){return HexFormat.of().formatHex(digest.digest());}
    }
}
