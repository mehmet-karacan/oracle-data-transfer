package datatransfer.sqlclient;

import datatransfer.codec.EncodedValue;
import datatransfer.model.*;
import java.util.*;

/**
 * Oracle Data Transfer SQL istemcisinin gerçek veritabanı, servis, kullanıcı ve schema kapsamını denetler.
 * Sürücü ve metadata sürüm doğrulamasının yerine geçmez. Bu altı alan istemcinin kendi oturumunda karşılaştırılır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class SqlTargetIdentity {
    private static final List<String> FIELDS=List.of("DB_UNIQUE_NAME","DB_NAME","CON_NAME","SERVICE_NAME","SESSION_USER","CURRENT_SCHEMA");
    private static final ColumnMetadata VALUE=new ColumnMetadata("VALUE","VARCHAR2",null,4000,null,null,512,"C",true,1,false,false,false,null,null,false,null,"BINARY");
    private SqlTargetIdentity(){}
    static String render(TargetIdentity expected,String marker) {
        Objects.requireNonNull(expected);
        if(marker==null||!marker.matches("ODT_[A-Za-z0-9_]{1,160}"))throw new IllegalArgumentException("Hedef kimlik kontrol işareti geçersiz.");
        String[] values={expected.dbUniqueName(),expected.dbName(),expected.containerName(),expected.serviceName(),expected.sessionUser(),expected.currentSchema()};
        var predicates=new ArrayList<String>();var literals=new OracleSqlLiteral();
        for(int index=0;index<FIELDS.size();index++) {
            String value=values[index];
            if(value==null&&index!=2||value!=null&&(value.isBlank()||value.length()>512))throw new IllegalArgumentException("Hedef oturum kimliği eksik veya sınır dışında.");
            String expression="SYS_CONTEXT('USERENV','"+FIELDS.get(index)+"')";
            if(value==null)predicates.add(expression+" IS NOT NULL");
            else {
                String literal=literals.render(new EncodedValue(OracleType.VARCHAR2,value,null),VALUE);
                // RAW karşılaştırması oturumun dilsel eşitlik ayarlarından bağımsızdır. DECODE NULL farkını da yakalar.
                predicates.add("DECODE(UTL_RAW.CAST_TO_RAW("+expression+"),\nUTL_RAW.CAST_TO_RAW("+literal+"),1,0)=0");
            }
        }
        return "DECLARE n PLS_INTEGER;\nBEGIN\nSELECT COUNT(*) INTO n FROM DUAL WHERE\n"+String.join("\nOR ",predicates)
            +";\nIF n<>0 THEN RAISE_APPLICATION_ERROR(-20983,'ODT_TARGET_IDENTITY'); END IF;\nDBMS_OUTPUT.PUT_LINE('"+marker+"');\nEND;\n/\n";
    }
}
