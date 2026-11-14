package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.decision.DecisionAction;
import datatransfer.mapping.TargetRow;
import datatransfer.model.*;
import datatransfer.oracle.OracleKeyComparison;
import java.util.*;

/**
 * Oracle Data Transfer dönüşmüş unique değerlerini yazımı yapacak SQL oturumunda denetler.
 * Mevcut UPDATE ve yeniden kullanma hedefi adaylardan çıkarılır. Kontrol veri yazmaz veya commit yapmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class SqlUniqueCheck {
    static String render(TargetRow row,TableMetadata table,OracleTextRules text) {
        if(!row.table().equals(table.table()))throw new IllegalArgumentException("Unique kontrol tablo kapsamı değişti.");
        var rules=new LinkedHashSet<List<String>>();
        table.constraints().stream().filter(c->c.enabled()&&Set.of("P","U").contains(c.type())).forEach(c->rules.add(c.columns()));
        for(var index:table.indexes())if(index.unique()) {
            if(index.expressionBased()||!"VALID".equals(index.status())||!table.columns().keySet().containsAll(index.columns()))throw new IllegalArgumentException("Unique indeks güvenilir biçimde sorgulanamıyor.");
            rules.add(index.columns());
        }
        String qualified=OracleIdentifier.quote(row.table().owner())+"."+OracleIdentifier.quote(row.table().name());
        var sql=new StringBuilder("DECLARE n PLS_INTEGER;\nBEGIN\n");var literal=new OracleSqlLiteral();
        for(var names:rules) {
            if(!Collections.disjoint(names,row.pendingColumns()))throw new IllegalArgumentException("Unique kontrol bekleyen anahtar içeriyor.");
            var predicates=new ArrayList<String>();boolean allNull=true;
            for(String name:names) {
                var column=table.columns().get(name);var value=row.values().get(name);
                if(column==null||value==null||value.lob()!=null)throw new IllegalArgumentException("Unique kontrol değeri eksik.");
                String expression=OracleIdentifier.quote(name);
                if(value.value()==null){predicates.add(expression+" IS NULL");continue;}
                allNull=false;
                if(OracleKeyComparison.isText(value.type())){expression+=" COLLATE "+OracleKeyComparison.collation(column.collation());value=new EncodedValue(value.type(),text.pad(value.value(),column),value.zoneId());}
                predicates.add(expression+" = "+literal.render(value,column));
            }
            if(allNull)continue;
            if(row.action()==DecisionAction.UPDATE||row.action()==DecisionAction.SKIP_REUSE)
                predicates.add("NOT ("+new SqlRowReader(table,text).predicate(new TargetRowId(row.table(),row.key()))+")");
            sql.append("SELECT COUNT(*) INTO n FROM ").append(qualified).append(" WHERE\n").append(String.join("\nAND ",predicates)).append(";\nIF n<>0 THEN RAISE_APPLICATION_ERROR(-20984,'ODT_MAPPED_UNIQUE'); END IF;\n");
        }
        return sql.append("END;\n/\n").toString();
    }
    private SqlUniqueCheck(){}
}
