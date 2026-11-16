package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.model.*;
import datatransfer.oracle.OracleKeyComparison;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Oracle Data Transfer beklenen skaler görüntüsünü Oracle anonim bloğunda gerçek satırla karşılaştırır.
 * Farkta hata yükseltir. İstenirse satırı kilitler. Yazım, commit veya istemci çıktısı üretmez.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
final class SqlImageGuard {
    private final TableMetadata table;private final OracleTextRules text;
    SqlImageGuard(TableMetadata table,OracleTextRules text){this.table=Objects.requireNonNull(table);this.text=Objects.requireNonNull(text);}
    /** Beklenen kolonların tamamını kontrol eder. Metin eşitliği oturum NLS ayarından bağımsızdır. */
    String render(TargetRowId target,Map<String,EncodedValue> expected,boolean lock) {
        if(!target.table().equals(table.table())||expected.isEmpty()||!table.columns().keySet().containsAll(expected.keySet())
            ||!expected.keySet().containsAll(target.key().columns()))throw new IllegalArgumentException("SQL görüntü kontrol kapsamı geçersiz.");
        var names=expected.keySet().stream().sorted().toList();var literals=new OracleSqlLiteral();
        String qualified=OracleIdentifier.quote(table.table().owner())+"."+OracleIdentifier.quote(table.table().name());
        var sql=new StringBuilder("DECLARE\n");var variables=new ArrayList<String>();
        for(int i=0;i<names.size();i++) {
            String name=names.get(i);var column=table.columns().get(name);var value=expected.get(name);
            if(value==null)throw new IllegalArgumentException("SQL görüntü değeri eksik.");
            if(OracleKeyComparison.isText(value.type()))value=new EncodedValue(value.type(),text.pad(value.value(),column),value.zoneId());
            String declaration=qualified+"."+OracleIdentifier.quote(name)+"%TYPE";variables.add("v"+i);
            sql.append("v").append(i).append(' ').append(declaration).append(";\ne").append(i).append(' ').append(declaration)
                .append(" := ").append(literals.render(value,column)).append(";\n");
        }
        sql.append("BEGIN\nSELECT ").append(String.join(",\n",names.stream().map(OracleIdentifier::quote).toList()))
            .append("\nINTO ").append(String.join(",",variables)).append("\nFROM ").append(qualified).append("\nWHERE ")
            .append(new SqlRowReader(table,text).predicate(target)).append(lock?"\nFOR UPDATE WAIT 30;\n":";\n");
        for(int i=0;i<names.size();i++) {
            var type=expected.get(names.get(i)).type();String actual="v"+i,wanted="e"+i;
            sql.append("IF (").append(actual).append(" IS NULL AND ").append(wanted).append(" IS NOT NULL) OR (")
                .append(actual).append(" IS NOT NULL AND ").append(wanted).append(" IS NULL) THEN\n").append(fail()).append("END IF;\n")
                .append("IF ").append(actual).append(" IS NOT NULL AND ").append(wanted).append(" IS NOT NULL THEN\n");
            if(OracleKeyComparison.isText(type)) {
                sql.append("IF LENGTH4(").append(actual).append(")<>LENGTH4(").append(wanted).append(") THEN\n").append(fail()).append("END IF;\n")
                    .append("FOR p IN 0..TRUNC((LENGTH4(").append(actual).append(")-1)/128) LOOP\nIF UTL_RAW.COMPARE(\n")
                    .append("UTL_I18N.STRING_TO_RAW(SUBSTR4(").append(actual).append(",p*128+1,128),'AL16UTF16'),\n")
                    .append("UTL_I18N.STRING_TO_RAW(SUBSTR4(").append(wanted).append(",p*128+1,128),'AL16UTF16'))<>0 THEN")
                    .append('\n').append(fail()).append("END IF;\nEND LOOP;\n");
            }else {
                String difference=type==OracleType.RAW?"UTL_RAW.LENGTH("+actual+")<>UTL_RAW.LENGTH("+wanted+") OR UTL_RAW.COMPARE("+actual+","+wanted+")<>0":actual+"<>"+wanted;
                if(type==OracleType.TIMESTAMP_WITH_TIME_ZONE)difference+=" OR UTL_RAW.COMPARE(UTL_RAW.CAST_TO_RAW(TO_CHAR("+actual+",'TZR TZH:TZM')),UTL_RAW.CAST_TO_RAW(TO_CHAR("+wanted+",'TZR TZH:TZM')))<>0";
                sql.append("IF ").append(difference).append(" THEN\n").append(fail()).append("END IF;\n");
            }
            sql.append("END IF;\n");
        }
        sql.append("END;\n/\n");String result=sql.toString();
        if(result.getBytes(StandardCharsets.UTF_8).length>1024*1024||result.lines().anyMatch(line->line.getBytes(StandardCharsets.UTF_8).length>2000))
            throw new IllegalArgumentException("SQL görüntü bloğu boyut sınırını aşıyor.");
        return result;
    }
    private String fail(){return "RAISE_APPLICATION_ERROR(-20985,'ODT_IMAGE_CHANGED');\n";}
}
