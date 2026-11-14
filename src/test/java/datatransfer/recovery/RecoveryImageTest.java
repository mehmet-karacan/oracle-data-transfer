package datatransfer.recovery;

import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.model.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer kurtarma görüntüsünün tip, NULL ve LOB içeriğini boyutu sabit özetlerle karşılaştırmasını sınar.
 * Veritabanına bağlanmaz. Paket içi LOB kimliği veri değişikliği sayılmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class RecoveryImageTest {
    private final TargetRowId target=new TargetRowId(new TableId("T","ITEMS"),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,"1"))));
    @Test void preservesTypesNullsWhitespaceAndExactColumnScope()throws Exception {
        var values=Map.of("ID",new EncodedValue(OracleType.NUMBER,"1",null),"NOTE",new EncodedValue(OracleType.VARCHAR2,"secret ",null));
        var image=RecoveryImage.from(target,values);assertTrue(image.matches(values));
        for(var replacement:List.of(new EncodedValue(OracleType.VARCHAR2,"secret",null),new EncodedValue(OracleType.NVARCHAR2,"secret ",null),new EncodedValue(OracleType.VARCHAR2,null,null))) {
            var changed=new HashMap<>(values);changed.put("NOTE",replacement);assertFalse(image.matches(changed));
        }
        assertFalse(image.matches(Map.of("ID",values.get("ID"))));var extra=new HashMap<>(values);extra.put("OTHER",values.get("ID"));assertFalse(image.matches(extra));
        assertFalse(image.toString().contains("secret"));assertThrows(UnsupportedOperationException.class,()->image.columns().clear());
    }
    @Test void lobIdentityIsIgnoredButContentLengthAndNullAreNot()throws Exception {
        var before=new EncodedValue(OracleType.CLOB,null,null,new LobReference("old",4,2,"a".repeat(64)));
        var image=RecoveryImage.from(target,Map.of("LOB_COLUMN",before));
        assertTrue(image.matches(Map.of("LOB_COLUMN",new EncodedValue(OracleType.CLOB,null,null,new LobReference("new",4,2,"a".repeat(64))))));
        for(var changed:List.of(new EncodedValue(OracleType.CLOB,null,null,new LobReference("old",4,2,"b".repeat(64))),new EncodedValue(OracleType.CLOB,null,null,new LobReference("old",4,3,"a".repeat(64))),new EncodedValue(OracleType.CLOB,null,null)))assertFalse(image.matches(Map.of("LOB_COLUMN",changed)));
    }
    @Test void largeScalarDoesNotRemainInTheRecoveryImage()throws Exception {
        var image=RecoveryImage.from(target,Map.of("NOTE",new EncodedValue(OracleType.VARCHAR2,"z".repeat(1_000_000),null)));
        assertEquals(64,image.columns().get("NOTE").length());assertTrue(image.matches(Map.of("NOTE",new EncodedValue(OracleType.VARCHAR2,"z".repeat(1_000_000),null))));
    }
}
