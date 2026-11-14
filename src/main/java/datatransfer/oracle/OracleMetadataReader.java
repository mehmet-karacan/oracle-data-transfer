package datatransfer.oracle;

import java.util.*;
import datatransfer.model.*;
import datatransfer.profile.ValidationIssue;
import java.sql.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Oracle sözlük görünümlerinden profilin tablo, kolon, anahtar ve ilişki bilgilerini okur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleMetadataReader {
    /** Parent tabloyu referans alan ve mevcut kullanıcının görebildiği çocuk FK ilişkilerini okur. */
    public List<ForeignKeyMetadata> incomingRelations(OracleSession session,TableId table) throws SQLException {
        var result=new ArrayList<ForeignKeyMetadata>();
        String sql="SELECT C.OWNER,C.TABLE_NAME,C.CONSTRAINT_NAME,C.R_OWNER,C.R_CONSTRAINT_NAME,C.STATUS,C.VALIDATED,C.DEFERRABLE,C.DELETE_RULE "
            +"FROM ALL_CONSTRAINTS C JOIN ALL_CONSTRAINTS P ON P.OWNER=C.R_OWNER AND P.CONSTRAINT_NAME=C.R_CONSTRAINT_NAME "
            +"WHERE P.OWNER=? AND P.TABLE_NAME=? AND C.CONSTRAINT_TYPE='R' ORDER BY C.OWNER,C.TABLE_NAME,C.CONSTRAINT_NAME";
        try(var statement=prepare(session,sql,table.owner(),table.name());var rows=statement.executeQuery()){
            while(rows.next())result.add(new ForeignKeyMetadata(new TableId(rows.getString(1),rows.getString(2)),rows.getString(3),
                constraintColumns(session,rows.getString(1),rows.getString(3)),table,constraintColumns(session,rows.getString(4),rows.getString(5)),
                "ENABLED".equals(rows.getString(6)),"VALIDATED".equals(rows.getString(7)),"DEFERRABLE".equals(rows.getString(8)),rows.getString(9)));
        }
        return List.copyOf(result);
    }
    /** Kaynak profildeki nesneleri okur. Veri veya sequence değeri değiştirmez. */
    public MetadataSnapshot inspect(OracleSession session, Profile profile) throws SQLException { return inspect(session,profile,MetadataSide.SOURCE); }

    /** Seçilen taraftaki nesneleri okur ve görünmeyen nesneleri açık sorun olarak döndürür. */
    public MetadataSnapshot inspect(OracleSession session, Profile profile, MetadataSide side) throws SQLException {
        if (!new datatransfer.profile.ProfileValidator().validate(profile).valid())
            throw new datatransfer.profile.ProfileFormatException("Metadata keşfi için geçerli profil gereklidir.");
        Objects.requireNonNull(side,"Metadata tarafı gereklidir.");
        var tables = new LinkedHashMap<TableId,TableMetadata>();
        var sequences = new LinkedHashMap<TableId,SequenceMetadata>();
        var issues = new ArrayList<ValidationIssue>();
        for (int i=0; i<profile.tables().size(); i++) {
            var definition = profile.tables().get(i);
            var table = side == MetadataSide.SOURCE ? definition.table() : definition.target();
            var metadata = inspectTable(session,table);
            if (metadata.isPresent()) tables.put(table,metadata.get());
            else issues.add(new ValidationIssue("TABLE_NOT_VISIBLE","$.tables["+i+"]","Tablo görünmüyor veya mevcut değil. Yetkiyi ve adı kontrol edin."));
            if (side == MetadataSide.TARGET && definition.idStrategy().type() == IdStrategyType.SEQUENCE) {
                var sequence = definition.idStrategy().sequence();
                var found = inspectSequence(session,sequence);
                if (found.isPresent()) sequences.put(sequence,found.get());
                else issues.add(new ValidationIssue("SEQUENCE_NOT_VISIBLE","$.tables["+i+"].idStrategy","Sequence görünmüyor veya mevcut değil."));
            }
        }
        return new MetadataSnapshot(identity(session),side,tables,sequences,issues,java.time.Instant.now());
    }

    /** Tablo sözlük bilgilerini ve SELECT erişimini salt okunur sorgularla denetler. */
    public Optional<TableMetadata> inspectTable(OracleSession session, TableId table) throws SQLException {
        boolean temporary;
        try (var statement = prepare(session,"SELECT TEMPORARY FROM ALL_TABLES WHERE OWNER=? AND TABLE_NAME=?",table.owner(),table.name()); var rows = statement.executeQuery()) {
            if (!rows.next()) return Optional.empty();
            temporary = "Y".equals(rows.getString(1));
        }
        var columns = columns(session,table);
        var constraints = constraints(session,table);
        var indexes = indexes(session,table);
        var triggers = triggers(session,table);
        boolean selectable = false;
        try (var statement = prepare(session,"SELECT 1 FROM " + quote(table.owner()) + "." + quote(table.name()) + " WHERE 1=0"); var rows = statement.executeQuery()) {
            selectable = true;
        } catch (SQLException error) { if (error.getErrorCode()!=942 && error.getErrorCode()!=1031) throw error; }
        var policies = new HashSet<String>(); boolean policiesVisible = true;
        try (var statement = prepare(session,"SELECT POLICY_NAME FROM ALL_POLICIES WHERE OBJECT_OWNER=? AND OBJECT_NAME=? AND ENABLE='YES'",table.owner(),table.name()); var rows = statement.executeQuery()) {
            while (rows.next()) policies.add(rows.getString(1));
        } catch (SQLException error) {
            if (error.getErrorCode()==942 || error.getErrorCode()==1031) policiesVisible = false; else throw error;
        }
        return Optional.of(new TableMetadata(table,temporary,columns,constraints,indexes,triggers,selectable,policiesVisible,policies,privileges(session,table)));
    }

    private Map<String,ColumnMetadata> columns(OracleSession session, TableId table) throws SQLException {
        var result = new LinkedHashMap<String,ColumnMetadata>();
        var identities = new HashMap<String,String[]>();
        try (var statement = prepare(session,"SELECT COLUMN_NAME, GENERATION_TYPE, SEQUENCE_NAME FROM ALL_TAB_IDENTITY_COLS WHERE OWNER=? AND TABLE_NAME=?",table.owner(),table.name()); var rows=statement.executeQuery()) {
            while(rows.next()) identities.put(rows.getString(1),new String[]{rows.getString(2),rows.getString(3)});
        }
        String sql = "SELECT COLUMN_NAME,DATA_TYPE,DATA_TYPE_OWNER,DATA_LENGTH,DATA_PRECISION,DATA_SCALE,CHAR_LENGTH,CHAR_USED,NULLABLE,"
            + "INTERNAL_COLUMN_ID,VIRTUAL_COLUMN,HIDDEN_COLUMN,USER_GENERATED,IDENTITY_COLUMN,DEFAULT_ON_NULL,COLLATION,DATA_DEFAULT "
            + "FROM ALL_TAB_COLS WHERE OWNER=? AND TABLE_NAME=? AND (HIDDEN_COLUMN='NO' OR USER_GENERATED='YES') ORDER BY INTERNAL_COLUMN_ID";
        try(var statement=prepare(session,sql,table.owner(),table.name()); var rows=statement.executeQuery()) {
            while(rows.next()) {
                String name=rows.getString("COLUMN_NAME"); var identity=identities.get(name);
                result.put(name,new ColumnMetadata(name,rows.getString("DATA_TYPE"),rows.getString("DATA_TYPE_OWNER"),rows.getInt("DATA_LENGTH"),
                    integer(rows,"DATA_PRECISION"),integer(rows,"DATA_SCALE"),rows.getInt("CHAR_LENGTH"),rows.getString("CHAR_USED"),"Y".equals(rows.getString("NULLABLE")),
                    rows.getInt("INTERNAL_COLUMN_ID"),"YES".equals(rows.getString("VIRTUAL_COLUMN")),"YES".equals(rows.getString("HIDDEN_COLUMN")),
                    "YES".equals(rows.getString("IDENTITY_COLUMN")),identity==null?null:identity[0],identity==null?null:identity[1],
                    "YES".equals(rows.getString("DEFAULT_ON_NULL")),rows.getString("DATA_DEFAULT"),rows.getString("COLLATION")));
            }
        }
        return result;
    }

    private List<ConstraintMetadata> constraints(OracleSession session,TableId table) throws SQLException {
        var result=new ArrayList<ConstraintMetadata>();
        String sql="SELECT C.OWNER,C.CONSTRAINT_NAME,C.CONSTRAINT_TYPE,C.STATUS,C.VALIDATED,C.DEFERRABLE,C.DEFERRED,C.R_OWNER,C.R_CONSTRAINT_NAME,C.DELETE_RULE,R.TABLE_NAME REF_TABLE "
            +"FROM ALL_CONSTRAINTS C LEFT JOIN ALL_CONSTRAINTS R ON R.OWNER=C.R_OWNER AND R.CONSTRAINT_NAME=C.R_CONSTRAINT_NAME "
            +"WHERE C.OWNER=? AND C.TABLE_NAME=? AND C.CONSTRAINT_TYPE IN ('P','U','R') ORDER BY C.CONSTRAINT_NAME";
        try(var statement=prepare(session,sql,table.owner(),table.name()); var rows=statement.executeQuery()) {
            while(rows.next()) {
                String refOwner=rows.getString("R_OWNER"),refTable=rows.getString("REF_TABLE"),refConstraint=rows.getString("R_CONSTRAINT_NAME");
                result.add(new ConstraintMetadata(rows.getString("OWNER"),rows.getString("CONSTRAINT_NAME"),rows.getString("CONSTRAINT_TYPE"),
                    constraintColumns(session,rows.getString("OWNER"),rows.getString("CONSTRAINT_NAME")),"ENABLED".equals(rows.getString("STATUS")),
                    "VALIDATED".equals(rows.getString("VALIDATED")),"DEFERRABLE".equals(rows.getString("DEFERRABLE")),"DEFERRED".equals(rows.getString("DEFERRED")),
                    refTable==null?null:new TableId(refOwner,refTable),refConstraint==null?List.of():constraintColumns(session,refOwner,refConstraint),rows.getString("DELETE_RULE")));
            }
        }
        return result;
    }

    private List<String> constraintColumns(OracleSession session,String owner,String name) throws SQLException {
        var result=new ArrayList<String>();
        try(var statement=prepare(session,"SELECT COLUMN_NAME FROM ALL_CONS_COLUMNS WHERE OWNER=? AND CONSTRAINT_NAME=? ORDER BY POSITION",owner,name); var rows=statement.executeQuery()) {
            while(rows.next()) result.add(rows.getString(1));
        }
        return result;
    }

    private List<IndexMetadata> indexes(OracleSession session,TableId table) throws SQLException {
        var result=new ArrayList<IndexMetadata>();
        try(var statement=prepare(session,"SELECT OWNER,INDEX_NAME,UNIQUENESS,INDEX_TYPE,STATUS FROM ALL_INDEXES WHERE TABLE_OWNER=? AND TABLE_NAME=? ORDER BY OWNER,INDEX_NAME",table.owner(),table.name()); var rows=statement.executeQuery()) {
            while(rows.next()) {
                String owner=rows.getString(1),name=rows.getString(2),type=rows.getString(4);
                var columns=new ArrayList<String>();
                try(var detail=prepare(session,"SELECT COLUMN_NAME FROM ALL_IND_COLUMNS WHERE INDEX_OWNER=? AND INDEX_NAME=? ORDER BY COLUMN_POSITION",owner,name);var values=detail.executeQuery()) {
                    while(values.next()) columns.add(values.getString(1));
                }
                result.add(new IndexMetadata(owner,name,"UNIQUE".equals(rows.getString(3)),type,rows.getString(5),columns,type!=null&&type.contains("FUNCTION-BASED")));
            }
        }
        return result;
    }

    private List<TriggerMetadata> triggers(OracleSession session,TableId table) throws SQLException {
        var result=new ArrayList<TriggerMetadata>();
        try(var statement=prepare(session,"SELECT OWNER,TRIGGER_NAME,TRIGGER_TYPE,TRIGGERING_EVENT,STATUS,TRIGGER_BODY FROM ALL_TRIGGERS WHERE TABLE_OWNER=? AND TABLE_NAME=? ORDER BY OWNER,TRIGGER_NAME",table.owner(),table.name()); var rows=statement.executeQuery()) {
            while(rows.next()) {
                String owner=rows.getString(1),name=rows.getString(2),type=rows.getString(3),event=rows.getString(4),status=rows.getString(5),body=rows.getString(6);
                var written=new HashSet<String>();
                try(var detail=prepare(session,"SELECT COLUMN_NAME FROM ALL_TRIGGER_COLS WHERE TRIGGER_OWNER=? AND TRIGGER_NAME=? AND COLUMN_USAGE LIKE '%OUT%'",owner,name); var values=detail.executeQuery()) {
                    while(values.next()) written.add(values.getString(1));
                }
                boolean visible=body!=null&&!body.isBlank();
                result.add(new TriggerMetadata(owner,name,type,event,"ENABLED".equals(status),visible,
                    visible?sha256(owner+"\n"+name+"\n"+type+"\n"+event+"\n"+body):null,written));
            }
        }
        return result;
    }

    private Set<String> privileges(OracleSession session,TableId table) throws SQLException {
        if(table.owner().equals(session.connection().getMetaData().getUserName())) return Set.of("SELECT","INSERT","UPDATE","DELETE","REFERENCES");
        var result=new HashSet<String>();
        String sql="SELECT PRIVILEGE FROM ALL_TAB_PRIVS WHERE TABLE_SCHEMA=? AND TABLE_NAME=? AND "
            +"(GRANTEE=SYS_CONTEXT('USERENV','SESSION_USER') OR GRANTEE='PUBLIC' OR GRANTEE IN (SELECT ROLE FROM SESSION_ROLES))";
        try(var statement=prepare(session,sql,table.owner(),table.name());var rows=statement.executeQuery()){while(rows.next())result.add(rows.getString(1));}
        try(var statement=prepare(session,"SELECT PRIVILEGE FROM SESSION_PRIVS WHERE PRIVILEGE IN ('SELECT ANY TABLE','READ ANY TABLE','INSERT ANY TABLE','UPDATE ANY TABLE','DELETE ANY TABLE')");var rows=statement.executeQuery()){
            while(rows.next())result.add(rows.getString(1).split(" ")[0]);
        }
        return result;
    }

    /** Sequence için NEXTVAL veya CURRVAL çağırmadan sözlük değerlerini okur. */
    public Optional<SequenceMetadata> inspectSequence(OracleSession session,TableId sequence) throws SQLException {
        if(sequence==null)return Optional.empty();
        try(var statement=prepare(session,"SELECT MIN_VALUE,MAX_VALUE,INCREMENT_BY,CYCLE_FLAG,ORDER_FLAG,CACHE_SIZE,SCALE_FLAG,SHARDED_FLAG,SESSION_FLAG FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER=? AND SEQUENCE_NAME=?",sequence.owner(),sequence.name());var rows=statement.executeQuery()) {
            if(!rows.next())return Optional.empty();
            return Optional.of(new SequenceMetadata(sequence,rows.getBigDecimal(1),rows.getBigDecimal(2),rows.getBigDecimal(3),"Y".equals(rows.getString(4)),"Y".equals(rows.getString(5)),rows.getLong(6),"Y".equals(rows.getString(7)),"Y".equals(rows.getString(8)),"Y".equals(rows.getString(9))));
        }
    }

    /** Belirtilen owner içindeki erişilebilir tabloları döndürür. Views ve synonym çözümlemez. */
    public List<TableId> listTables(OracleSession session,String owner) throws SQLException {
        var result=new ArrayList<TableId>();
        try(var statement=prepare(session,"SELECT OWNER,TABLE_NAME FROM ALL_TABLES WHERE OWNER=? ORDER BY TABLE_NAME",owner);var rows=statement.executeQuery()){
            while(rows.next())result.add(new TableId(rows.getString(1),rows.getString(2)));
        }
        return List.copyOf(result);
    }

    /** Hedef bağlama için gerçek servis, PDB, kullanıcı ve sürüm bilgilerini okur. */
    public TargetIdentity identity(OracleSession session) throws SQLException {
        var metadata=session.connection().getMetaData();
        String sql="SELECT SYS_CONTEXT('USERENV','DB_UNIQUE_NAME'),SYS_CONTEXT('USERENV','DB_NAME'),SYS_CONTEXT('USERENV','CON_NAME'),"
            +"SYS_CONTEXT('USERENV','SERVICE_NAME'),SYS_CONTEXT('USERENV','SESSION_USER'),SYS_CONTEXT('USERENV','CURRENT_SCHEMA') FROM DUAL";
        try(var statement=prepare(session,sql);var rows=statement.executeQuery()){
            if(!rows.next())throw new SQLException("Oracle oturum kimliği okunamadı.");
            return new TargetIdentity(rows.getString(1),rows.getString(2),rows.getString(3),rows.getString(4),rows.getString(5),rows.getString(6),metadata.getDatabaseMajorVersion(),metadata.getDatabaseProductVersion(),metadata.getDriverVersion());
        }
    }

    private PreparedStatement prepare(OracleSession session,String sql,String...parameters) throws SQLException {
        var statement=session.connection().prepareStatement(sql);
        try { statement.setQueryTimeout(30); for(int i=0;i<parameters.length;i++)statement.setString(i+1,parameters[i]); return statement; }
        catch(SQLException error){statement.close();throw error;}
    }
    private Integer integer(ResultSet rows,String column)throws SQLException {int value=rows.getInt(column);return rows.wasNull()?null:value;}
    private String quote(String identifier){return OracleIdentifier.quote(identifier);}
    private String sha256(String text){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException error){throw new IllegalStateException(error);}}
}
