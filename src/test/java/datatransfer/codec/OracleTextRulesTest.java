package datatransfer.codec;

import datatransfer.model.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle karakter kümesi dönüşümünde kayıp, byte sınırı ve emoji dolgusunu sürücünün gerçek dönüştürücüsüyle sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OracleTextRulesTest {
    @Test void rejectsCharactersAbsentFromTargetCharsetWithoutReplacement() {
        var rules=new OracleTextRules(1,2000);
        assertDoesNotThrow(()->rules.validate("abc",column("VARCHAR2",10,10,"B")));
        assertThrows(IllegalArgumentException.class,()->rules.validate("Çağrı",column("VARCHAR2",20,20,"B")));
        assertDoesNotThrow(()->rules.validate("Çağrı 😀",column("NVARCHAR2",40,20,"C")));
    }
    @Test void countsBytesAndNationalSurrogatesAndPadsFixedText() {
        var rules=new OracleTextRules(873,2000);
        assertThrows(IllegalArgumentException.class,()->rules.validate("😀",column("VARCHAR2",3,3,"B")));
        assertDoesNotThrow(()->rules.validate("😀",column("VARCHAR2",4,1,"C")));
        assertThrows(IllegalArgumentException.class,()->rules.validate("😀",column("NVARCHAR2",2,1,"C")));
        assertEquals("ş  ",rules.pad("ş",column("CHAR",4,4,"B")));
        assertEquals("😀 ",rules.pad("😀",column("NCHAR",6,3,"C")));
        assertEquals("😀  ",rules.pad("😀",column("CHAR",12,3,"C")));
        var legacyUtf8=new OracleTextRules(871,2000);
        assertThrows(IllegalArgumentException.class,()->legacyUtf8.validate("😀",column("VARCHAR2",6,1,"C")));
    }
    private static ColumnMetadata column(String type,int bytes,int characters,String semantics) {
        return new ColumnMetadata("V",type,null,bytes,null,null,characters,semantics,true,1,false,false,false,null,null,false,null,null);
    }
}
