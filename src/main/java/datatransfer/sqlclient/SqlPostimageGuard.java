package datatransfer.sqlclient;

import datatransfer.codec.OracleTextRules;
import datatransfer.conflict.TargetRowId;
import datatransfer.model.*;
import datatransfer.oracle.OracleCapabilities;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/**
 * Oracle Data Transfer skaler son görüntülerini SQL oturumundaki geçici CLOB bind içinde özetlerle saklar.
 * Aynı kaydı son kontrolde yeniden okur. Sonraki yazımın değiştirdiği audit alanlarını da reddeder.
 * Kalıcı nesne kurmaz, iş verisi yazmaz, commit yapmaz ve açık satır değerlerini çıktılamaz.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
final class SqlPostimageGuard {
    private final TableMetadata table;private final OracleTextRules text;
    SqlPostimageGuard(TableMetadata table,OracleTextRules text){this.table=Objects.requireNonNull(table);this.text=Objects.requireNonNull(text);}
    /** Oturuma özgü bind değişkenini ve yalnız özetleri tutacak boş geçici CLOB'u oluşturur. */
    String initialize(String binding) {
        String variable=variable(binding);
        return "VARIABLE "+binding+" CLOB\nBEGIN\nDBMS_LOB.CREATETEMPORARY("+variable+",FALSE,DBMS_LOB.SESSION);\nEND;\n/\n";
    }
    /** İşlem sırasındaki gerçek görüntüyü tek SHA-256 özeti olarak sona ekler. Sıra atlanamaz. */
    String capture(TargetRowId target,List<String> names,String binding,int ordinal) {
        String variable=variable(binding);int offset=offset(ordinal);
        return render(target,names,"IF "+variable+" IS NULL OR NVL(DBMS_LOB.ISTEMPORARY("+variable+"),0)<>1 OR DBMS_LOB.GETLENGTH("+variable+")<>"+offset+" THEN\n"+fail()+"END IF;\n",
            "DBMS_LOB.WRITEAPPEND("+variable+",64,RAWTOHEX(h));\n");
    }
    /** Aynı kolonları yeniden özetler. Kaydedilmiş görüntü yoksa veya farklıysa hata verir. */
    String verify(TargetRowId target,List<String> names,String binding,int ordinal) {
        String variable=variable(binding);int offset=offset(ordinal);
        return render(target,names,"IF "+variable+" IS NULL OR NVL(DBMS_LOB.ISTEMPORARY("+variable+"),0)<>1 OR DBMS_LOB.GETLENGTH("+variable+")<"+(offset+64L)+" THEN\n"+fail()+"END IF;\n",
            "IF UTL_RAW.COMPARE(UTL_RAW.CAST_TO_RAW(DBMS_LOB.SUBSTR("+variable+",64,"+(offset+1L)+")),UTL_RAW.CAST_TO_RAW(RAWTOHEX(h)))<>0 THEN\n"+fail()+"END IF;\n");
    }
    /** Bütün işlemler bittikten sonra eksik veya fazla kayıt özeti kalmadığını doğrular. */
    String requireCount(String binding,int count) {
        String variable=variable(binding);int length=offset(count);
        return "BEGIN\nIF "+variable+" IS NULL OR NVL(DBMS_LOB.ISTEMPORARY("+variable+"),0)<>1 OR DBMS_LOB.GETLENGTH("+variable+")<>"+length+" THEN\n"+fail()+"END IF;\nEND;\n/\n";
    }
    /** Geçici özet alanını bırakır. Ana transaction sonucunu değiştirmez. */
    String release(String binding) {
        String variable=variable(binding);
        return "BEGIN\nIF "+variable+" IS NOT NULL AND DBMS_LOB.ISTEMPORARY("+variable+")=1 THEN DBMS_LOB.FREETEMPORARY("+variable+"); END IF;\n"+variable+":=NULL;\nEND;\n/\n";
    }
    private String render(TargetRowId target,List<String> names,String before,String after) {
        if(!target.table().equals(table.table())||names.isEmpty()||new HashSet<>(names).size()!=names.size()||!table.columns().keySet().containsAll(names)||!names.containsAll(target.key().columns()))
            throw new IllegalArgumentException("SQL son görüntü kapsamı geçersiz.");
        var types=names.stream().map(name->new OracleCapabilities().supportedType(table.columns().get(name)).orElseThrow()).toList();
        if(types.stream().anyMatch(type->Set.of(OracleType.BLOB,OracleType.CLOB,OracleType.NCLOB).contains(type)))throw new IllegalArgumentException("SQL son görüntü kontrolü skaler kolon gerektirir.");
        String qualified=OracleIdentifier.quote(table.table().owner())+"."+OracleIdentifier.quote(table.table().name());
        var sql=new StringBuilder("DECLARE\nh RAW(32):=HEXTORAW('").append(seed(names,types)).append("');\n");var variables=new ArrayList<String>();
        for(int i=0;i<names.size();i++){variables.add("v"+i);sql.append("v").append(i).append(' ').append(qualified).append('.').append(OracleIdentifier.quote(names.get(i))).append("%TYPE;\n");}
        sql.append("PROCEDURE add_part(p RAW) IS BEGIN\nSELECT STANDARD_HASH(UTL_RAW.CONCAT(h,p),'SHA256') INTO h FROM DUAL;\nEND;\nBEGIN\n").append(before)
            .append("SELECT ").append(String.join(",\n",names.stream().map(OracleIdentifier::quote).toList())).append("\nINTO ").append(String.join(",",variables)).append("\nFROM ").append(qualified)
            .append("\nWHERE ").append(new SqlRowReader(table,text).predicate(target)).append(";\n");
        for(int i=0;i<names.size();i++)append(sql,"v"+i,types.get(i));
        sql.append(after).append("END;\n/\n");String result=sql.toString();
        if(result.getBytes(StandardCharsets.UTF_8).length>1_048_576||result.lines().anyMatch(line->line.getBytes(StandardCharsets.UTF_8).length>2000))throw new IllegalArgumentException("SQL son görüntü bloğu boyut sınırını aşıyor.");
        return result;
    }
    private static void append(StringBuilder sql,String variable,OracleType type) {
        String value=switch(type) {
            case NUMBER->"TO_CHAR("+variable+",'TM9','NLS_NUMERIC_CHARACTERS=''.,''')";
            case DATE->"TO_CHAR("+variable+",'J HH24:MI:SS','NLS_DATE_LANGUAGE=American NLS_CALENDAR=Gregorian')";
            case TIMESTAMP->"TO_CHAR("+variable+",'J HH24:MI:SS.FF9','NLS_DATE_LANGUAGE=American NLS_CALENDAR=Gregorian')";
            case TIMESTAMP_WITH_TIME_ZONE->"TO_CHAR("+variable+",'J HH24:MI:SS.FF9 TZH:TZM TZR','NLS_DATE_LANGUAGE=American NLS_CALENDAR=Gregorian')";
            case VARCHAR2,NVARCHAR2,CHAR,NCHAR,RAW->variable;
            default->throw new IllegalArgumentException("SQL son görüntü tipi desteklenmiyor.");
        };
        boolean raw=type==OracleType.RAW;String length=raw?"UTL_RAW.LENGTH("+value+")":"LENGTH4("+value+")";int chunk=raw?512:128;
        String part=raw?"UTL_RAW.SUBSTR("+value+",(k-1)*512+1,LEAST(512,"+length+"-(k-1)*512))":"UTL_I18N.STRING_TO_RAW(SUBSTR4("+value+",(k-1)*128+1,128),'AL16UTF16')";
        sql.append("IF ").append(variable).append(" IS NULL THEN\nadd_part(HEXTORAW('00'));\nELSE\nadd_part(HEXTORAW('01'));\nFOR k IN 1..CEIL(").append(length).append('/').append(chunk)
            .append(") LOOP\nadd_part(UTL_RAW.CONCAT(HEXTORAW('02'),\n").append(part).append("));\nEND LOOP;\nEND IF;\nadd_part(HEXTORAW('03'));\n");
    }
    private String seed(List<String> names,List<OracleType> types) {
        var data=new StringBuilder("ODT_POSTIMAGE_1\n");field(data,table.table().owner());field(data,table.table().name());
        for(int i=0;i<names.size();i++){field(data,names.get(i));field(data,types.get(i).name());}
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data.toString().getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException error){throw new IllegalStateException("SHA-256 bulunamadı.",error);}
    }
    private static void field(StringBuilder data,String value){data.append(value.length()).append(':').append(value).append('\n');}
    private static String variable(String binding) {
        if(binding==null||!binding.matches("ODT_[A-Za-z0-9_]{1,26}"))throw new IllegalArgumentException("SQL son görüntü bind adı geçersiz.");return ":"+binding;
    }
    private static int offset(int ordinal) {
        if(ordinal<0||ordinal>Integer.MAX_VALUE/64-1)throw new IllegalArgumentException("SQL son görüntü sırası geçersiz.");return ordinal*64;
    }
    private static String fail(){return "RAISE_APPLICATION_ERROR(-20990,'ODT_POSTIMAGE_CHANGED');\n";}
}
