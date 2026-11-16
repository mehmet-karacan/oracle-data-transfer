package datatransfer.sqlclient;

import datatransfer.codec.EncodedValue;
import datatransfer.model.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

/**
 * Oracle Data Transfer tablosunun indeks, trigger, constraint, VPD ve gelen FK envanterini SQL ile yeniden denetler.
 * Eklenen veya kaldırılan sözlük satırını ve durum değişimini reddeder. DDL çalıştırmaz veya yetki vermez.
 * Nesne gövdeleri için SqlObjectGuard ayrıca kullanılmalıdır. Kısmi FK görünürlüğünü tam görünürlük saymaz.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
final class SqlTableInventory {
    private final List<Catalog> catalogs;
    private SqlTableInventory(List<Catalog> catalogs){this.catalogs=List.copyOf(catalogs);}
    /** Gelen FK için çağıranın doğruladığı aynı ALL veya DBA görünürlüğünü korur. Yetki hatasında geri dönüş yapmaz. */
    static SqlTableInventory capture(Connection connection,TableId table,boolean globalReferences)throws SQLException {
        if(table==null||!OracleIdentifier.valid(table.owner())||!OracleIdentifier.valid(table.name()))throw new IllegalArgumentException("SQL envanter tablo kapsamı geçersiz.");
        String owner=literal(table.owner()),name=literal(table.name());var catalogs=new ArrayList<Catalog>();
        try {
            catalogs.add(read(connection,select("ALL_TABLES",List.of("OWNER","TABLE_NAME","TEMPORARY","PARTITIONED"),scope("OWNER",owner,"TABLE_NAME",name))));
            if(catalogs.getFirst().rows().size()!=1)throw new SQLException("Envanter tablosu görünmüyor.");
            catalogs.add(read(connection,select("ALL_INDEXES",List.of("OWNER","INDEX_NAME","UNIQUENESS","INDEX_TYPE","STATUS","VISIBILITY"),scope("TABLE_OWNER",owner,"TABLE_NAME",name))));
            catalogs.add(read(connection,select("ALL_TRIGGERS",List.of("OWNER","TRIGGER_NAME","TRIGGER_TYPE","TRIGGERING_EVENT","STATUS"),scope("TABLE_OWNER",owner,"TABLE_NAME",name))));
            catalogs.add(read(connection,select("ALL_CONSTRAINTS",List.of("OWNER","CONSTRAINT_NAME","CONSTRAINT_TYPE","STATUS","VALIDATED","DEFERRABLE","DEFERRED","R_OWNER","R_CONSTRAINT_NAME","DELETE_RULE"),scope("OWNER",owner,"TABLE_NAME",name))));
            catalogs.add(read(connection,select("ALL_POLICIES",List.of("POLICY_GROUP","POLICY_NAME","PF_OWNER","PACKAGE","FUNCTION","SEL","INS","UPD","DEL","IDX","CHK_OPTION","ENABLE","STATIC_POLICY","POLICY_TYPE","LONG_PREDICATE","COMMON","INHERITED"),scope("OBJECT_OWNER",owner,"OBJECT_NAME",name))));
            String constraints=globalReferences?"SYS.DBA_CONSTRAINTS":"ALL_CONSTRAINTS",columns=globalReferences?"SYS.DBA_CONS_COLUMNS":"ALL_CONS_COLUMNS";
            String relations=constraints+" C JOIN "+constraints+" P ON P.OWNER COLLATE BINARY=C.R_OWNER AND P.CONSTRAINT_NAME COLLATE BINARY=C.R_CONSTRAINT_NAME\n"
                +"JOIN "+columns+" CC ON CC.OWNER COLLATE BINARY=C.OWNER AND CC.CONSTRAINT_NAME COLLATE BINARY=C.CONSTRAINT_NAME\n"
                +"JOIN "+columns+" PC ON PC.OWNER COLLATE BINARY=P.OWNER AND PC.CONSTRAINT_NAME COLLATE BINARY=P.CONSTRAINT_NAME AND PC.POSITION=CC.POSITION";
            var fields=List.of("C.OWNER","C.TABLE_NAME","C.CONSTRAINT_NAME","C.STATUS","C.VALIDATED","C.DEFERRABLE","C.DEFERRED","C.DELETE_RULE",
                "C.R_OWNER","C.R_CONSTRAINT_NAME","CC.COLUMN_NAME","TO_CHAR(CC.POSITION,'FM999999990','NLS_NUMERIC_CHARACTERS=''.,''')","PC.COLUMN_NAME");
            catalogs.add(read(connection,query(relations,fields,scope("P.OWNER",owner,"P.TABLE_NAME",name)+" AND C.CONSTRAINT_TYPE='R'")));
            if(catalogs.stream().mapToInt(c->c.rows().size()).sum()>10000)throw new IllegalArgumentException("SQL envanter kayıt sınırı aşıldı.");
            var result=new SqlTableInventory(catalogs);result.render();return result;
        }catch(SQLException failure){throw new SQLException("SQL tablo envanteri doğrulanamadı. Oracle kodu: "+failure.getErrorCode(),failure.getSQLState(),failure.getErrorCode());}
    }
    /** Bütün envanterlerin satır sayısını ve her özgün satırın tam alanlarını Oracle içinde karşılaştırır. */
    String render() {
        var sql=new StringBuilder("DECLARE n PLS_INTEGER;\nBEGIN\n");
        for(var catalog:catalogs) {
            count(sql,catalog.query(),null,catalog.rows().size());
            for(var row:catalog.rows()) {
                var conditions=new ArrayList<String>();
                for(int i=0;i<row.values().size();i++)conditions.add("DECODE(UTL_RAW.CAST_TO_RAW(q.C"+i+"),\nUTL_RAW.CAST_TO_RAW("+literal(row.values().get(i))+"),1,0)=1");
                count(sql,catalog.query(),String.join("\nAND ",conditions),1);
            }
        }
        sql.append("END;\n/\n");String result=sql.toString();
        if(result.getBytes(StandardCharsets.UTF_8).length>1_048_576||result.lines().anyMatch(line->line.getBytes(StandardCharsets.UTF_8).length>2000))
            throw new IllegalArgumentException("SQL envanter bloğu boyut sınırını aşıyor.");
        return result;
    }
    private static void count(StringBuilder sql,String query,String conditions,int expected) {
        sql.append("SELECT COUNT(*) INTO n FROM (\n").append(query).append("\n) q");
        if(conditions!=null)sql.append(" WHERE\n").append(conditions);
        sql.append(";\nIF n<>").append(expected).append(" THEN RAISE_APPLICATION_ERROR(-20987,'ODT_INVENTORY_CHANGED'); END IF;\n");
    }
    private static Catalog read(Connection connection,String sql)throws SQLException {
        var result=new ArrayList<CatalogRow>();var unique=new HashSet<CatalogRow>();
        try(var statement=connection.prepareStatement(sql)) {
            statement.setQueryTimeout(30);statement.setFetchSize(128);
            try(var rows=statement.executeQuery()) {
                int count=rows.getMetaData().getColumnCount();
                while(rows.next()) {
                    if(result.size()>=10000)throw new IllegalArgumentException("SQL envanter kayıt sınırı aşıldı.");
                    var values=new ArrayList<String>();
                    for(int i=1;i<=count;i++){String value=rows.getString(i);if(value!=null&&value.length()>2048)throw new IllegalArgumentException("SQL envanter alan sınırı aşıldı.");values.add(value);}
                    var row=new CatalogRow(values);if(!unique.add(row))throw new SQLException("SQL envanter satırı tekil değil.");result.add(row);
                }
            }
        }
        return new Catalog(sql,result);
    }
    private static String select(String source,List<String> fields,String predicate) {
        return query(source,fields.stream().map(OracleIdentifier::quote).toList(),predicate);
    }
    private static String scope(String ownerField,String owner,String nameField,String name) {
        return ownerField+" COLLATE BINARY="+owner+" AND "+nameField+" COLLATE BINARY="+name;
    }
    private static String query(String source,List<String> fields,String predicate) {
        var selected=new ArrayList<String>();for(int i=0;i<fields.size();i++)selected.add(fields.get(i)+" C"+i);
        return "SELECT "+String.join(",\n",selected)+"\nFROM "+source+"\nWHERE "+predicate;
    }
    private static String literal(String value) {
        var column=new ColumnMetadata("CATALOG_VALUE","VARCHAR2",null,8192,null,null,2048,"C",true,1,false,false,false,null,null,false,null,"BINARY");
        return new OracleSqlLiteral().render(new EncodedValue(OracleType.VARCHAR2,value,null),column);
    }
    /**
     * NULL sözlük alanlarını koruyarak bir satırın karşılaştırılacak değerlerini saklar.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    private record CatalogRow(List<String> values){private CatalogRow{values=Collections.unmodifiableList(new ArrayList<>(values));}}
    /**
     * Sabit uygulama sorgusunu ve görünen envanter satırlarını birlikte tutar.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    private record Catalog(String query,List<CatalogRow> rows){private Catalog{rows=List.copyOf(rows);}}
}
