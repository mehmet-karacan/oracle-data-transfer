package datatransfer.sqlclient;

import datatransfer.codec.EncodedValue;
import datatransfer.model.*;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer istemci satır protokolünde sıra, eksik parça, Unicode ve boyut sınırlarını sınar.
 * Beklenen değerler elle yazılır. Bozuk akış doğrulanmış satır sonucu vermemelidir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class SqlRowImageTest {
    @Test void joinsUtf16PartsAndPreservesNullAndRaw()throws Exception {
        var row=new SqlRowImage("ODT_test",List.of(column("T",OracleType.NVARCHAR2),column("N",OracleType.NUMBER),column("R",OracleType.RAW)),1024);
        row.accept("ODT_test_DATA:0:0:0041D83DDE0000270026000A");row.accept("ODT_test_DATA:0:1:END");
        row.accept("ODT_test_DATA:1:0:NULL");row.accept("ODT_test_DATA:2:0:00FF");row.accept("ODT_test_DATA:2:1:END");
        row.finish();assertEquals("A😀'&\n",row.values().get("T").value());assertNull(row.values().get("N").value());assertEquals("00FF",row.values().get("R").value());
        assertThrows(UnsupportedOperationException.class,()->row.values().put("T",new EncodedValue(OracleType.NVARCHAR2,"changed",null)));
        assertFalse(row.toString().contains("A😀"));
    }
    @Test void incompleteOrReorderedOrDuplicateFramesCannotComplete()throws Exception {
        var row=new SqlRowImage("ODT_test",List.of(column("T",OracleType.NVARCHAR2)),1024);
        assertThrows(IOException.class,row::finish);assertThrows(IllegalStateException.class,row::values);
        assertThrows(IOException.class,()->row.accept("ODT_test_DATA:0:1:0041"));
        var duplicate=new SqlRowImage("ODT_test",List.of(column("T",OracleType.NVARCHAR2)),1024);
        duplicate.accept("ODT_test_DATA:0:0:0041");assertThrows(IOException.class,()->duplicate.accept("ODT_test_DATA:0:0:0042"));
        assertThrows(IOException.class,duplicate::finish);
    }
    @Test void malformedUtf16EmptyNonNullAndExcessBytesFailClosed()throws Exception {
        for(String hex:List.of("D800","00","XYZ","")) {
            var row=new SqlRowImage("ODT_test",List.of(column("T",OracleType.NVARCHAR2)),1024);
            assertThrows(IOException.class,()->{row.accept("ODT_test_DATA:0:0:"+hex);row.accept("ODT_test_DATA:0:1:END");row.finish();});
        }
        var small=new SqlRowImage("ODT_test",List.of(column("T",OracleType.NVARCHAR2)),1);
        assertThrows(IOException.class,()->{small.accept("ODT_test_DATA:0:0:00410042");small.accept("ODT_test_DATA:0:1:END");small.finish();});
    }
    @Test void readyMarkerCannotBypassIncompleteRow()throws Exception {
        var row=new SqlRowImage("ODT_test",List.of(column("T",OracleType.NVARCHAR2)),1024);
        var output=new SqlClientOutput();output.expect("ODT_test",row);
        for(char c:"ODT_test\n".toCharArray())output.accept(c);
        assertFalse(output.matched());assertThrows(IOException.class,output::requireHealthy);assertThrows(IllegalStateException.class,row::values);
    }
    static ColumnMetadata column(String name,OracleType type){return new ColumnMetadata(name,type.name(),null,4000,null,null,2000,"C",true,1,false,false,false,null,null,false,null,null);}
}
