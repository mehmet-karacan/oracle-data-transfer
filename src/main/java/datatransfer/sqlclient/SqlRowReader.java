package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.oracle.OracleKeyComparison;
import datatransfer.model.*;
import datatransfer.oracle.OracleCapabilities;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Oracle Data Transfer hedef satırını istemcinin kendi transaction oturumundan okuyan anonim blok üretir.
 * Değerler kısa hex çerçevelerle döner. Eksik satır veya sorgu hatası yutulmaz, commit yapılmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class SqlRowReader {
    private final TableMetadata table;private final OracleTextRules text;
    SqlRowReader(TableMetadata table,OracleTextRules text){this.table=Objects.requireNonNull(table);this.text=Objects.requireNonNull(text);}
    String render(TargetRowId target,List<String> selected,boolean lock,String marker) {
        if(!target.table().equals(table.table())||selected.isEmpty()||new HashSet<>(selected).size()!=selected.size()||!table.columns().keySet().containsAll(selected)
            ||marker==null||!marker.matches("ODT_[A-Za-z0-9_]{1,160}"))throw new IllegalArgumentException("İstemci satır kapsamı geçersiz.");
        if(table.constraints().stream().noneMatch(c->c.enabled()&&c.validated()&&Set.of("P","U").contains(c.type())&&c.columns().equals(target.key().columns())))throw new IllegalArgumentException("İstemci satırı etkin benzersiz anahtar gerektirir.");
        String qualified=OracleIdentifier.quote(table.table().owner())+"."+OracleIdentifier.quote(table.table().name());
        var sql=new StringBuilder("DECLARE\n  p PLS_INTEGER;\n");var variables=new ArrayList<String>();
        for(int i=0;i<selected.size();i++){String variable="v"+i;variables.add(variable);sql.append("  ").append(variable).append(' ').append(qualified).append('.').append(OracleIdentifier.quote(selected.get(i))).append("%TYPE;\n");}
        sql.append("BEGIN\n  SELECT ").append(String.join(",\n",selected.stream().map(OracleIdentifier::quote).toList())).append("\n  INTO ").append(String.join(",\n",variables)).append("\n  FROM ").append(qualified).append("\n  WHERE ").append(predicate(target)).append(lock?"\n  FOR UPDATE WAIT 30;\n":";\n");
        for(int i=0;i<selected.size();i++)emit(sql,variables.get(i),new OracleCapabilities().supportedType(table.columns().get(selected.get(i))).orElseThrow(),marker+"_DATA:"+i+":");
        sql.append("  DBMS_OUTPUT.PUT_LINE('").append(marker).append("');\nEND;\n/\n");
        if(sql.toString().getBytes(StandardCharsets.UTF_8).length>1024*1024||sql.toString().lines().anyMatch(line->line.getBytes(StandardCharsets.UTF_8).length>2000))throw new IllegalArgumentException("İstemci okuma bloğu boyut sınırını aşıyor.");
        return sql.toString();
    }
    String predicate(TargetRowId target) {
        if(!target.table().equals(table.table())||table.constraints().stream().noneMatch(c->c.enabled()&&c.validated()&&Set.of("P","U").contains(c.type())&&c.columns().equals(target.key().columns())))throw new IllegalArgumentException("İstemci anahtarı tablo kapsamı dışında.");
        var predicates=new ArrayList<String>();
        for(int i=0;i<target.key().columns().size();i++) {
            String name=target.key().columns().get(i);var metadata=table.columns().get(name);var key=target.key().values().get(i);
            if(metadata==null||metadata.nullable()||key.value()==null)throw new IllegalArgumentException("İstemci anahtarı zorunlu kolon gerektirir.");
            String expression=OracleIdentifier.quote(name);var value=new EncodedValue(key.type(),key.value(),null);
            if(OracleKeyComparison.isText(key.type())){expression+=" COLLATE "+OracleKeyComparison.collation(metadata.collation());value=new EncodedValue(key.type(),text.pad(key.value(),metadata),null);}
            predicates.add(expression+" = "+new OracleSqlLiteral().render(value,metadata));
        }
        return String.join("\n  AND ",predicates);
    }
    private void emit(StringBuilder sql,String variable,OracleType type,String prefix) {
        String value=switch(type) {
            case NUMBER->"TO_CHAR("+variable+",'TM9','NLS_NUMERIC_CHARACTERS=''.,''')";
            case DATE->"LTRIM(TO_CHAR("+variable+",'SYYYY-MM-DD\"T\"HH24:MI:SS','NLS_DATE_LANGUAGE=American'),' +')";
            case TIMESTAMP->"LTRIM(TO_CHAR("+variable+",'SYYYY-MM-DD\"T\"HH24:MI:SS.FF9','NLS_DATE_LANGUAGE=American'),' +')";
            case TIMESTAMP_WITH_TIME_ZONE->"LTRIM(TO_CHAR("+variable+",'SYYYY-MM-DD\"T\"HH24:MI:SS.FF9TZH:TZM','NLS_DATE_LANGUAGE=American'),' +')||CHR(10)||TO_CHAR("+variable+",'TZR')";
            case VARCHAR2,NVARCHAR2,CHAR,NCHAR,RAW->variable;
            default->throw new IllegalArgumentException("İstemci satırı skaler tip gerektirir.");
        };
        boolean raw=type==OracleType.RAW;String length=raw?"UTL_RAW.LENGTH("+value+")":"LENGTH4("+value+")";int chunk=raw?512:128;
        String payload=raw?"UTL_RAW.SUBSTR("+value+",(k-1)*512+1,LEAST(512,"+length+"-(k-1)*512))":"UTL_I18N.STRING_TO_RAW(SUBSTR4("+value+",(k-1)*128+1,128),'AL16UTF16')";
        sql.append("  IF ").append(variable).append(" IS NULL THEN\n    DBMS_OUTPUT.PUT_LINE('").append(prefix).append("0:NULL');\n  ELSE\n    p:=0;\n    FOR k IN 1..CEIL(").append(length).append('/').append(chunk).append(") LOOP\n      DBMS_OUTPUT.PUT_LINE('").append(prefix).append("'||TO_CHAR(p,'FM9999990')||':'||RAWTOHEX(").append(payload).append("));\n      p:=p+1;\n    END LOOP;\n    DBMS_OUTPUT.PUT_LINE('").append(prefix).append("'||TO_CHAR(p,'FM9999990')||':END');\n  END IF;\n");
    }
}
