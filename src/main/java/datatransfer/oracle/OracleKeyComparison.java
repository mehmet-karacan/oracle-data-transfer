package datatransfer.oracle;

import datatransfer.model.OracleType;
import java.util.Set;

/**
 * Oracle Data Transfer anahtar sorgularının constraint karşılaştırma collation kuralını oturum NLS ayarından ayırır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleKeyComparison {
    private OracleKeyComparison(){}
    /** Metin karşılaştırması gerektiren Oracle tiplerini belirtir. */
    public static boolean isText(OracleType type){return Set.of(OracleType.CHAR,OracleType.NCHAR,OracleType.VARCHAR2,OracleType.NVARCHAR2).contains(type);}
    /** Metadata içindeki pseudo collation değerini constraint'in sabit karşılaştırma varyantına çevirir. */
    public static String collation(String name) {
        if(name==null)return "BINARY";
        switch(name) {
            case "USING_NLS_COMP","USING_NLS_SORT","USING_NLS_SORT_CS":return "BINARY";
            case "USING_NLS_COMP_CI":return "BINARY_CI";
            case "USING_NLS_COMP_AI":return "BINARY_AI";
            default:break;
        }
        if(name.startsWith("USING_"))throw new IllegalArgumentException("Pseudo collation kuralı doğrulanamıyor.");
        if(!name.matches("[A-Z][A-Z0-9_]{0,127}"))throw new IllegalArgumentException("Kolon collation bilgisi geçersiz.");return name;
    }
}
