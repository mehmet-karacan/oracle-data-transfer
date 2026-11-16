package datatransfer.sqlclient;

import datatransfer.codec.EncodedValue;
import datatransfer.model.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

/**
 * Oracle Data Transfer tablo, indeks veya trigger tanımını aynı Oracle metadata dönüşümüyle özetler.
 * SQL bloğu tanım değişmişse hata yükseltir. DDL çalıştırmaz ve oturum dönüşüm ayarını değiştirmez.
 * Tek nesneyi denetler. Yeni nesne eklenmesini bulacak envanter kontrolü çağıranın sorumluluğudur.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
final class SqlObjectGuard {
    private static final int CHARS=500;
    private final String definition;private final long length;private final List<Part> hashes;
    private SqlObjectGuard(String definition,long length,List<Part> hashes){this.definition=definition;this.length=length;this.hashes=List.copyOf(hashes);}
    /** Mevcut nesnenin DDL metnini dışarı vermeden Oracle tarafından hesaplanan parça özetlerini alır. */
    static SqlObjectGuard capture(Connection connection,String type,TableId object)throws SQLException {
        if(!Set.of("TABLE","INDEX","TRIGGER").contains(type)||object==null||!OracleIdentifier.valid(object.owner())||!OracleIdentifier.valid(object.name()))
            throw new IllegalArgumentException("SQL nesne kontrol kapsamı geçersiz.");
        String definition=definition(type,object);Clob ddl=null;
        try(var call=connection.prepareCall("DECLARE\n"+definition+"BEGIN ? := odt_definition; END;")) {
            call.setQueryTimeout(30);call.registerOutParameter(1,Types.CLOB);call.execute();ddl=call.getClob(1);
            if(ddl==null)throw new SQLException("Metadata tanımı bulunamadı.");long length=ddl.length();
            if(length<1||length>1_048_576)throw new IllegalArgumentException("SQL nesne tanımı boyut sınırının dışında.");
            var hashes=new ArrayList<Part>();
            try(var query=connection.prepareStatement("SELECT RAWTOHEX(STANDARD_HASH(S,'SHA256')),LENGTH2(S) FROM (SELECT DBMS_LOB.SUBSTR(?,500,?) S FROM DUAL)")) {
                query.setQueryTimeout(30);
                for(long offset=1;offset<=length;) {
                    query.setClob(1,ddl);query.setLong(2,offset);
                    try(var rows=query.executeQuery()) {
                        if(!rows.next())throw new SQLException("Metadata özeti bulunamadı.");String hash=rows.getString(1);
                        int units=rows.getInt(2);
                        if(hash==null||!hash.matches("[0-9A-F]{64}")||units<1||units>CHARS+1||units>length-offset+1||rows.next())throw new SQLException("Metadata özeti geçersiz.");
                        hashes.add(new Part(offset,units,hash));offset+=units;
                    }
                }
            }
            var guard=new SqlObjectGuard(definition,length,hashes);guard.render();return guard;
        }catch(SQLException failure){throw new SQLException("SQL nesne tanımı doğrulanamadı. Oracle kodu: "+failure.getErrorCode(),failure.getSQLState(),failure.getErrorCode());}
        finally{if(ddl!=null)ddl.free();}
    }
    /** Aynı tanımın uzunluğunu ve her parçasının SHA-256 değerini Oracle içinde yeniden karşılaştırır. */
    String render() {
        var sql=new StringBuilder("DECLARE\nd CLOB; h RAW(32); s VARCHAR2(4000);\n").append(definition).append("BEGIN\nd:=odt_definition;\n")
            .append("IF d IS NULL OR DBMS_LOB.GETLENGTH(d)<>").append(length).append(" THEN\n").append(fail()).append("END IF;\n");
        for(var part:hashes)sql.append("s:=DBMS_LOB.SUBSTR(d,500,").append(part.offset()).append(");\n")
            .append("SELECT STANDARD_HASH(s,'SHA256') INTO h FROM DUAL;\nIF LENGTH2(s)<>").append(part.units())
            .append(" OR h IS NULL OR h<>HEXTORAW('").append(part.hash()).append("') THEN\n").append(fail()).append("END IF;\n");
        sql.append(release()).append("EXCEPTION WHEN OTHERS THEN\n").append(release()).append("RAISE;\nEND;\n/\n");
        String result=sql.toString();
        if(result.getBytes(StandardCharsets.UTF_8).length>1_048_576||result.lines().anyMatch(line->line.getBytes(StandardCharsets.UTF_8).length>2000))
            throw new IllegalArgumentException("SQL nesne kontrol bloğu boyut sınırını aşıyor.");
        return result;
    }
    private static String definition(String type,TableId object) {
        String storage=type.equals("TRIGGER")?"":"DBMS_METADATA.SET_TRANSFORM_PARAM(t,'SEGMENT_ATTRIBUTES',FALSE);\n";
        return "FUNCTION odt_definition RETURN CLOB IS\nc NUMBER; t NUMBER; result CLOB;\nBEGIN\n"
            +"c:=DBMS_METADATA.OPEN('"+type+"');\nDBMS_METADATA.SET_FILTER(c,'SCHEMA',"+literal(object.owner())+");\n"
            +"DBMS_METADATA.SET_FILTER(c,'NAME',"+literal(object.name())+");\nt:=DBMS_METADATA.ADD_TRANSFORM(c,'DDL');\n"
            +"DBMS_METADATA.SET_TRANSFORM_PARAM(t,'DEFAULT',TRUE);\n"+storage
            +"result:=DBMS_METADATA.FETCH_CLOB(c);\nDBMS_METADATA.CLOSE(c);\nc:=NULL;\nRETURN result;\n"
            +"EXCEPTION WHEN OTHERS THEN\nIF c IS NOT NULL THEN DBMS_METADATA.CLOSE(c); END IF;\nRAISE;\nEND;\n";
    }
    private static String literal(String value) {
        var column=new ColumnMetadata("IDENTIFIER","VARCHAR2",null,512,null,null,128,"C",false,1,false,false,false,null,null,false,null,"BINARY");
        return new OracleSqlLiteral().render(new EncodedValue(OracleType.VARCHAR2,value,null),column);
    }
    private static String release(){return "IF d IS NOT NULL AND DBMS_LOB.ISTEMPORARY(d)=1 THEN DBMS_LOB.FREETEMPORARY(d); END IF;\n";}
    private static String fail(){return "RAISE_APPLICATION_ERROR(-20986,'ODT_OBJECT_CHANGED');\n";}
    /**
     * Oracle CLOB parçasının UCS2 konumunu ve gerçekten dönen uzunluğunu tutar. Emoji ortasından yeni okuma başlatmaz.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    private record Part(long offset,int units,String hash){}
}
