package datatransfer.codec;

import datatransfer.model.*;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tipli NDJSON sözleşmesinin kapalı alanlarını, anahtar bütünlüğünü ve UTF-8 sınırlarını yapay verilerle sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class RowJsonCodecTest {
    private final RowJsonCodec codec=new RowJsonCodec();
    private RowEnvelope row() {
        var id=new SourceRowId(new SourceDatabaseIdentity("TEST","TEST","PDB"),new TableId("APP","ITEMS"),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,"1"))));
        return new RowEnvelope(1,id,Map.of("ID",new EncodedValue(OracleType.NUMBER,"1",null),"TEXT",new EncodedValue(OracleType.NVARCHAR2,"Çağrı\n😀",null),"EMPTY",new EncodedValue(OracleType.BLOB,null,null,new LobReference("empty",0,-1,"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"))));
    }
    @Test void roundTripsTypedRowsAndKeepsPhysicalLineBoundaries()throws Exception {
        byte[] bytes=codec.encode(row(),4096);assertEquals('\n',bytes[bytes.length-1]);
        assertEquals(1,new String(bytes,StandardCharsets.UTF_8).chars().filter(c->c=='\n').count());
        var stream=new ByteArrayOutputStream();stream.write(bytes);stream.write(bytes);var input=new ByteArrayInputStream(stream.toByteArray());
        assertEquals(row(),codec.readNext(input,4096).orElseThrow());assertEquals(row(),codec.readNext(input,4096).orElseThrow());assertTrue(codec.readNext(input,4096).isEmpty());
    }
    @Test void rejectsUnknownDuplicateMissingAndIncorrectlyTypedFields()throws Exception {
        String json=new String(codec.encode(row(),4096),StandardCharsets.UTF_8);
        for(String bad:List.of(json.replace("\"formatVersion\":1","\"formatVersion\":1,\"formatVersion\":1"),
            json.replace("\"formatVersion\":1","\"formatVersion\":1,\"sql\":\"secret-marker\""),
            json.replace("\"formatVersion\":1","\"formatVersion\":2"),json.replace("\"value\":\"1\"","\"value\":1"),
            json.replace("\"zoneId\":null,",""))) {
            var error=assertThrows(IOException.class,()->codec.readNext(new ByteArrayInputStream(bad.getBytes(StandardCharsets.UTF_8)),4096));
            assertFalse(error.getMessage().contains("secret-marker"));
        }
    }
    @Test void rejectsOversizedTruncatedAndMalformedUtf8Rows()throws Exception {
        byte[] bytes=codec.encode(row(),4096);
        assertThrows(IOException.class,()->codec.encode(row(),bytes.length-1));
        assertThrows(IOException.class,()->codec.readNext(new ByteArrayInputStream(bytes),bytes.length-1));
        assertThrows(IOException.class,()->codec.readNext(new ByteArrayInputStream(Arrays.copyOf(bytes,bytes.length-1)),4096));
        assertThrows(IOException.class,()->codec.readNext(new ByteArrayInputStream(new byte[]{(byte)0xff,'\n'}),4096));
    }
    @Test void rejectsPayloadWhoseKeyDiffersFromSourceIdentity() {
        assertThrows(IllegalArgumentException.class,()->new RowEnvelope(1,row().id(),Map.of("ID",new EncodedValue(OracleType.NUMBER,"2",null))));
        assertThrows(IllegalArgumentException.class,()->new RowEnvelope(9,row().id(),row().values()));
    }
}
