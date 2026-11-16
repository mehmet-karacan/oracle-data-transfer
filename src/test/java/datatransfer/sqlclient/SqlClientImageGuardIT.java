package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.model.*;
import datatransfer.oracle.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer SQL görüntü kontrolünü gerçek SQLPlus ve SQLcl süreçlerinde çalıştırır.
 * Doğru metni kabul eder ve NLS ayarına rağmen farklı hassas metni reddeder. Veri yazmaz.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class SqlClientImageGuardIT {
    @TempDir Path directory;
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void acceptsOnlyTheExactImageInTheNativeClient(ClientExecutable.Kind kind)throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_NG","ID NUMBER PRIMARY KEY,V NVARCHAR2(1000)");String table=fixture.qualified(fixture.table("_NG"));
            String value="ğ".repeat(127)+"😀İ&'"+"ş".repeat(300);
            try(var insert=fixture.connection().prepareStatement("INSERT INTO "+table+" VALUES(1,?)")){insert.setNString(1,value);assertEquals(1,insert.executeUpdate());}
            fixture.connection().commit();var session=new OracleSession(fixture.connection());
            var metadata=new OracleMetadataReader().inspectTable(session,fixture.table("_NG")).orElseThrow();
            var guard=new SqlImageGuard(metadata,OracleTextRules.read(fixture.connection()));
            var target=new TargetRowId(fixture.table("_NG"),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,"1"))));
            var expected=new LinkedHashMap<String,EncodedValue>();expected.put("ID",new EncodedValue(OracleType.NUMBER,"1",null));expected.put("V",new EncodedValue(OracleType.NVARCHAR2,value,null));
            try(var channel=SqlClientTestSupport.open(kind,directory)) {
                String marker="ODT_"+UUID.randomUUID().toString().replace("-","");
                channel.exchange("ALTER SESSION SET NLS_COMP=LINGUISTIC;\nALTER SESSION SET NLS_SORT=BINARY_CI;\n"+guard.render(target,expected,false)+"SELECT '"+marker+"' FROM DUAL;\n",marker);
                expected.put("V",new EncodedValue(OracleType.NVARCHAR2,value.substring(0,value.length()-1)+"Ş",null));
                assertThrows(IOException.class,()->channel.exchange(guard.render(target,expected,false)+"SELECT '"+marker+"' FROM DUAL;\n",marker));
            }
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT V FROM "+table)){assertTrue(rows.next());assertEquals(value,rows.getNString(1));assertFalse(rows.next());}
        }
    }
}
