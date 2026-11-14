package datatransfer.oracle;

import datatransfer.model.*;
import java.sql.*;
import java.util.*;

/**
 * Oracle Data Transfer hedeflerine profil dışından gelen FK ilişkilerini salt okunur keşfeder.
 * DBA sözlük erişimi yoksa görünür ilişkileri kısmi olarak işaretler ve yetki değiştirmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleReferenceReader {
    /** Seçilen parent tabloların referanslarını okur. Yetki dışındaki sorgu hataları kısmi başarı sayılmaz. */
    public ReferenceCatalog inspect(OracleSession session,Collection<TableId> parents)throws SQLException {
        Objects.requireNonNull(session);Objects.requireNonNull(parents);
        var ordered=parents.stream().distinct().sorted(Comparator.comparing(TableId::owner).thenComparing(TableId::name)).toList();
        if(ordered.stream().anyMatch(t->!OracleIdentifier.valid(t.owner())||!OracleIdentifier.valid(t.name())))throw new IllegalArgumentException("Referans keşfi tablo adı geçersiz.");
        try{return inspect(session,ordered,true);}
        catch(SQLException error) {
            if(error.getErrorCode()!=942&&error.getErrorCode()!=1031)throw safe(error);
            try{return inspect(session,ordered,false);}catch(SQLException fallback){throw safe(fallback);}
        }
    }
    private ReferenceCatalog inspect(OracleSession session,List<TableId> parents,boolean global)throws SQLException {
        var all=new LinkedHashMap<TableId,List<ForeignKeyMetadata>>();long count=0;
        for(var table:parents) {
            var references=global?globalReferences(session,table):new OracleMetadataReader().incomingRelations(session,table);
            count+=references.size();if(count>10000)throw new SQLException("Gelen referans metadata sınırı aşıldı.");all.put(table,references);
        }
        return new ReferenceCatalog(global,all);
    }
    private List<ForeignKeyMetadata> globalReferences(OracleSession session,TableId table)throws SQLException {
        String sql="SELECT C.OWNER,C.TABLE_NAME,C.CONSTRAINT_NAME,C.R_OWNER,C.R_CONSTRAINT_NAME,C.STATUS,C.VALIDATED,C.DEFERRABLE,C.DELETE_RULE "
            +"FROM SYS.DBA_CONSTRAINTS C JOIN SYS.DBA_CONSTRAINTS P ON P.OWNER=C.R_OWNER AND P.CONSTRAINT_NAME=C.R_CONSTRAINT_NAME "
            +"WHERE P.OWNER=? AND P.TABLE_NAME=? AND C.CONSTRAINT_TYPE='R' ORDER BY C.OWNER,C.TABLE_NAME,C.CONSTRAINT_NAME";
        var result=new ArrayList<ForeignKeyMetadata>();
        try(var statement=session.connection().prepareStatement(sql)) {
            statement.setQueryTimeout(30);statement.setString(1,table.owner());statement.setString(2,table.name());
            try(var rows=statement.executeQuery()) {
                while(rows.next()) {
                    if(result.size()>=10000)throw new SQLException("Gelen referans metadata sınırı aşıldı.");
                    var child=columns(session,rows.getString(1),rows.getString(3));var parent=columns(session,rows.getString(4),rows.getString(5));
                    if(child.isEmpty()||child.size()!=parent.size())throw new SQLException("Gelen referans kolonları eksik.");
                    result.add(new ForeignKeyMetadata(new TableId(rows.getString(1),rows.getString(2)),rows.getString(3),child,table,parent,
                        "ENABLED".equals(rows.getString(6)),"VALIDATED".equals(rows.getString(7)),"DEFERRABLE".equals(rows.getString(8)),rows.getString(9)));
                }
            }
        }
        return List.copyOf(result);
    }
    private List<String> columns(OracleSession session,String owner,String constraint)throws SQLException {
        var values=new ArrayList<String>();
        try(var statement=session.connection().prepareStatement("SELECT COLUMN_NAME FROM SYS.DBA_CONS_COLUMNS WHERE OWNER=? AND CONSTRAINT_NAME=? ORDER BY POSITION")) {
            statement.setQueryTimeout(30);statement.setString(1,owner);statement.setString(2,constraint);
            try(var rows=statement.executeQuery()){while(rows.next())values.add(rows.getString(1));}
        }
        return List.copyOf(values);
    }
    private SQLException safe(SQLException error){return new SQLException("Gelen referans keşfi başarısız. Oracle kodu: "+error.getErrorCode(),error.getSQLState(),error.getErrorCode());}
}
