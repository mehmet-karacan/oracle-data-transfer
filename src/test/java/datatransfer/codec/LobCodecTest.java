package datatransfer.codec;

import datatransfer.model.*;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

/**
 * LOB akışının boyut sınırını, Unicode bütünlüğünü ve yarım yazım iptalini yapay akışlarla sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class LobCodecTest {
    private final LobCodec codec=new LobCodec();
    @Test void distinguishesEmptyContentFromNullAndHashesExactBytes() throws Exception {
        var store=new MemoryLobStore();var empty=codec.encodeBinary(new ByteArrayInputStream(new byte[0]),64,store);
        assertEquals(0,empty.byteLength());assertEquals(-1,empty.characterLength());
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",empty.sha256());
        assertNotEquals(new EncodedValue(OracleType.BLOB,null,null),new EncodedValue(OracleType.BLOB,null,null,empty));
    }
    @Test void encodesSupplementaryCharactersAcrossReaderBoundaries() throws Exception {
        var store=new MemoryLobStore();String text="ş😀a";
        var reader=new StringReader(text) { @Override public int read(char[] buffer,int offset,int length)throws IOException { return super.read(buffer,offset,Math.min(1,length)); } };
        var ref=codec.encodeText(reader,OracleType.NCLOB,7,store);
        assertEquals(7,ref.byteLength());assertEquals(4,ref.characterLength());assertArrayEquals(text.getBytes(StandardCharsets.UTF_8),store.data.get(ref.id()));
    }
    @Test void rejectsOversizeAndMalformedTextWithoutPublishingPartialLob() {
        var store=new MemoryLobStore();
        assertThrows(IOException.class,()->codec.encodeBinary(new ByteArrayInputStream(new byte[9]),8,store));
        assertThrows(IOException.class,()->codec.encodeText(new StringReader("😀"),OracleType.CLOB,3,store));
        assertThrows(IOException.class,()->codec.encodeText(new StringReader("\uD800"),OracleType.CLOB,64,store));
        assertTrue(store.data.isEmpty());assertEquals(3,store.aborted);
    }
    @Test void enforcesReal64MiBBoundaryWithoutBufferingWholeContent() throws Exception {
        long maximum=TransferLimits.defaults().maxLobBytes();
        LobSink discard=type->new LobWrite() {
            public OutputStream output(){return OutputStream.nullOutputStream();}
            public String finish(){return "discarded-test";}
            public void close(){}
        };
        assertEquals(maximum,codec.encodeBinary(new ZeroInput(maximum),maximum,discard).byteLength());
        assertThrows(IOException.class,()->codec.encodeBinary(new ZeroInput(maximum+1),maximum,discard));
    }
    /**
     * Büyük LOB sınır testi için sabit bellekle sıfır baytları üretir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class ZeroInput extends InputStream {
        private long remaining;
        ZeroInput(long remaining){this.remaining=remaining;}
        @Override public int read(){return remaining-- > 0?0:-1;}
        @Override public int read(byte[] bytes,int offset,int count){if(remaining==0)return -1;int n=(int)Math.min(remaining,count);java.util.Arrays.fill(bytes,offset,offset+n,(byte)0);remaining-=n;return n;}
    }
}
