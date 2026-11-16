package datatransfer.sqlclient;

import datatransfer.codec.EncodedValue;
import datatransfer.model.*;
import java.util.*;

/**
 * Oracle Data Transfer sequence ayarlarını SQL içinde doğrular. NEXTVAL veya CURRVAL çağırmaz.
 * Üretilmiş değerlerin ilerlemesini kabul eder. Üretim ayarları değişirse betik hata verir.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
final class SqlSequenceGuard {
    private final SequenceMetadata expected;
    SqlSequenceGuard(SequenceMetadata expected){this.expected=Objects.requireNonNull(expected);}
    String render() {
        var id=expected.sequence();
        if(id==null||!OracleIdentifier.valid(id.owner())||!OracleIdentifier.valid(id.name())||expected.minValue()==null||expected.maxValue()==null
            ||expected.incrementBy()==null||expected.incrementBy().signum()==0||expected.cacheSize()<0)throw new IllegalArgumentException("SQL sequence kapsamı geçersiz.");
        var column=new ColumnMetadata("IDENTIFIER","VARCHAR2",null,512,null,null,128,"C",false,1,false,false,false,null,null,false,null,"BINARY");
        var literal=new OracleSqlLiteral();
        var predicates=new ArrayList<String>();
        predicates.add("SEQUENCE_OWNER COLLATE BINARY="+literal.render(new EncodedValue(OracleType.VARCHAR2,id.owner(),null),column));
        predicates.add("SEQUENCE_NAME COLLATE BINARY="+literal.render(new EncodedValue(OracleType.VARCHAR2,id.name(),null),column));
        predicates.add("MIN_VALUE="+expected.minValue().toPlainString());predicates.add("MAX_VALUE="+expected.maxValue().toPlainString());
        predicates.add("INCREMENT_BY="+expected.incrementBy().toPlainString());predicates.add("CACHE_SIZE="+expected.cacheSize());
        predicates.add(flag("CYCLE_FLAG",expected.cycle()));predicates.add(flag("ORDER_FLAG",expected.ordered()));
        predicates.add(flag("SCALE_FLAG",expected.scalable()));predicates.add(flag("SHARDED_FLAG",expected.sharded()));predicates.add(flag("SESSION_FLAG",expected.sessionScoped()));
        return "DECLARE n PLS_INTEGER;\nBEGIN\nSELECT COUNT(*) INTO n FROM ALL_SEQUENCES WHERE\n"+String.join("\nAND ",predicates)
            +";\nIF n<>1 THEN RAISE_APPLICATION_ERROR(-20988,'ODT_SEQUENCE_CHANGED'); END IF;\nEND;\n/\n";
    }
    private String flag(String column,boolean enabled){return column+"='"+(enabled?"Y":"N")+"'";}
}
