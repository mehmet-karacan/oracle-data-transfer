package datatransfer.oracle;

import datatransfer.model.*;
import java.sql.*;
import java.util.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

/**
 * Oracle Data Transfer seçimini tek SCN üzerinden bind filtrelerle ve satır sınırıyla okur.
 * Eski görüntü okunamadığında güncel veriye geçmez. Hatalı okumanın kısmi sonucu kullanılmamalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleSnapshotReader implements AutoCloseable {
    public static final int MAX_KEY_BATCH=128;
    public static final int MAX_KEY_BINDS=1000;
    private final OracleSession session;
    private final long scn;
    private boolean closed;

    private OracleSnapshotReader(OracleSession session,long scn) { this.session=session;this.scn=scn; }
    /** Kaynak oturumundan tek bir SCN alır. Oturumun kapatma sorumluluğu çağırandadır. */
    public static OracleSnapshotReader open(OracleSession session) throws SQLException {
        Objects.requireNonNull(session);
        try(var statement=session.connection().prepareStatement("SELECT DBMS_FLASHBACK.GET_SYSTEM_CHANGE_NUMBER FROM DUAL")) {
            statement.setQueryTimeout(30);
            try(var rows=statement.executeQuery()) {
                if(!rows.next())throw new SelectionReadException("Kaynak SCN okunamadı.",0);
                long scn=rows.getBigDecimal(1).longValueExact();
                if(scn<=0)throw new SelectionReadException("Kaynak SCN geçersiz.",0);
                return new OracleSnapshotReader(session,scn);
            }
        } catch(SQLException error) { throw safeError(error); }
    }
    /** Bütün seçim sorgularında kullanılacak SCN değerini verir. */
    public long scn() { return scn; }
    /** Kaynak metadata ve oturum kimliğinin payload okuması sonunda değişmediğini doğrular. */
    public void verifyMetadata(MetadataSnapshot expected,Profile profile)throws SQLException {
        if(closed)throw new IllegalStateException("Seçim okuyucusu kapalı.");
        var actual=new OracleMetadataReader().inspect(session,profile);
        if(!expected.identity().equals(actual.identity())||!expected.tables().equals(actual.tables())||!actual.issues().isEmpty())
            throw new IllegalArgumentException("Kaynak metadata payload okuması sırasında değişti.");
    }
    /** Seçili kolonları bind filtrelerle okur. Callback yalnız çağrı süresince ResultSet kullanabilir. */
    public long read(TableMetadata table,List<String> columns,List<FilterPredicate> filters,long maxRows,RowConsumer consumer) throws SQLException {
        if(closed)throw new IllegalStateException("Seçim okuyucusu kapalı.");
        Objects.requireNonNull(consumer);
        if(table==null||columns==null||columns.isEmpty()||columns.size()!=new HashSet<>(columns).size()
            ||!table.columns().keySet().containsAll(columns)||filters==null||filters.isEmpty()
            ||maxRows<1||maxRows>TransferLimits.defaults().maxRows())throw new IllegalArgumentException("Seçim kapsamı geçersiz.");
        var parameters=new ArrayList<OracleValue>();
        var predicates=new ArrayList<String>();
        for(var filter:filters)predicates.add(predicate(table,filter,parameters));
        return execute(table,columns,String.join(" AND ",predicates),parameters,maxRows,consumer);
    }
    /** En fazla 128 anahtarı ve 1000 anahtar bind değerini aynı SCN sorgusunda okur. Anahtar başına ayrı sorgu açmaz. */
    public long readKeys(TableMetadata table,List<String> columns,List<KeyTuple> keys,RowConsumer consumer)throws SQLException {
        if(closed)throw new IllegalStateException("Seçim okuyucusu kapalı.");
        Objects.requireNonNull(consumer);
        if(table==null||columns==null||columns.isEmpty()||columns.size()!=new HashSet<>(columns).size()
            ||!table.columns().keySet().containsAll(columns)||keys==null||keys.isEmpty()||keys.size()>MAX_KEY_BATCH
            ||keys.stream().anyMatch(Objects::isNull)||keys.size()!=new HashSet<>(keys).size())throw new IllegalArgumentException("Anahtar okuma kapsamı geçersiz.");
        var names=keys.getFirst().columns();
        if((long)names.size()*keys.size()>MAX_KEY_BINDS||keys.stream().anyMatch(key->!key.columns().equals(names)))throw new IllegalArgumentException("Anahtar grubu şekli veya bind sınırı geçersiz.");
        var parameters=new ArrayList<OracleValue>();var alternatives=new ArrayList<String>();
        for(var key:keys) {
            var predicates=new ArrayList<String>();
            for(int index=0;index<names.size();index++)predicates.add(predicate(table,new FilterPredicate(names.get(index),FilterOperator.EQ,List.of(key.values().get(index))),parameters));
            alternatives.add("("+String.join(" AND ",predicates)+")");
        }
        return execute(table,columns,String.join(" OR ",alternatives),parameters,keys.size(),consumer);
    }
    private long execute(TableMetadata table,List<String> columns,String predicate,List<OracleValue> parameters,long maxRows,RowConsumer consumer)throws SQLException {
        String sql="SELECT "+String.join(",",columns.stream().map(OracleIdentifier::quote).toList())
            +" FROM "+OracleIdentifier.quote(table.table().owner())+"."+OracleIdentifier.quote(table.table().name())
            +" AS OF SCN ? WHERE "+predicate;
        try(var statement=session.connection().prepareStatement(sql)) {
            statement.setQueryTimeout(30);statement.setFetchSize(128);statement.setLong(1,scn);
            for(int i=0;i<parameters.size();i++)bind(statement,i+2,parameters.get(i));
            long count=0;
            try(var rows=statement.executeQuery()) {
                while(rows.next()) {
                    if(count>=maxRows)throw new SelectionReadException("Seçim kayıt sınırını aşıyor.",0);
                    consumer.accept(rows);count++;
                }
            }
            return count;
        } catch(SQLException error) { throw safeError(error); }
    }

    private String predicate(TableMetadata table,FilterPredicate filter,List<OracleValue> parameters) {
        if(filter==null||filter.operator()==null||!table.columns().containsKey(filter.column()))throw new IllegalArgumentException("Filtre kolonu veya işlemi geçersiz.");
        var column=table.columns().get(filter.column());
        var type=new OracleCapabilities().supportedType(column).orElseThrow(()->new IllegalArgumentException("Filtre tipi desteklenmiyor."));
        if(Set.of(OracleType.BLOB,OracleType.CLOB,OracleType.NCLOB).contains(type))throw new IllegalArgumentException("LOB filtresi desteklenmiyor.");
        int size=filter.values().size();
        boolean arity=switch(filter.operator()) {
            case IS_NULL,IS_NOT_NULL -> size==0;
            case IN -> size>0&&size<=1000;
            default -> size==1;
        };
        if(!arity||filter.values().stream().anyMatch(v->v.type()!=type||v.value()==null))throw new IllegalArgumentException("Filtre değerleri geçersiz.");
        String name=OracleIdentifier.quote(filter.column());
        String placeholder="?";
        if(type==OracleType.CHAR)placeholder="CAST(? AS CHAR("+column.charLength()+" CHAR))";
        if(type==OracleType.NCHAR)placeholder="CAST(? AS NCHAR("+column.charLength()+"))";
        parameters.addAll(filter.values());
        return switch(filter.operator()) {
            case IS_NULL -> name+" IS NULL";
            case IS_NOT_NULL -> name+" IS NOT NULL";
            case IN -> name+" IN ("+String.join(",",Collections.nCopies(size,placeholder))+")";
            case EQ -> name+" = "+placeholder;
            case NE -> name+" <> "+placeholder;
            case GT -> name+" > "+placeholder;
            case GE -> name+" >= "+placeholder;
            case LT -> name+" < "+placeholder;
            case LE -> name+" <= "+placeholder;
        };
    }

    private void bind(PreparedStatement statement,int position,OracleValue value) throws SQLException {
        switch(value.type()) {
            case NUMBER -> statement.setBigDecimal(position,new BigDecimal(value.value()));
            case VARCHAR2,CHAR -> statement.setString(position,value.value());
            case NVARCHAR2,NCHAR -> statement.setNString(position,value.value());
            case RAW -> statement.setBytes(position,HexFormat.of().parseHex(value.value()));
            case DATE,TIMESTAMP -> statement.setObject(position,LocalDateTime.parse(value.value()),Types.TIMESTAMP);
            case TIMESTAMP_WITH_TIME_ZONE -> statement.setObject(position,OffsetDateTime.parse(value.value()),Types.TIMESTAMP_WITH_TIMEZONE);
            default -> throw new IllegalArgumentException("Bind tipi desteklenmiyor.");
        }
    }

    private static SelectionReadException safeError(SQLException error) {
        if(error instanceof SelectionReadException selected)return selected;
        return new SelectionReadException("Tutarlı Oracle okuması başarısız. Kısmi seçim kullanılamaz. Oracle kodu: "+error.getErrorCode(),error.getErrorCode());
    }
    /** Bu okuyucuyu kapatır. Paylaşılan Oracle oturumunu kapatmaz. */
    @Override public void close() { closed=true; }
    /**
     * Geçerli satırı çağrı süresi içinde tüketen seçim adımını tanımlar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    @FunctionalInterface
    public interface RowConsumer {
        /** Bir satırı işler. Hata durumunda okuma tamamlanmamış sayılır. */
        void accept(ResultSet row) throws SQLException;
    }
}
