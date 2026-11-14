package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.codec.*;
import datatransfer.decision.*;
import datatransfer.conflict.PreviewHashes;
import datatransfer.oracle.*;
import oracle.jdbc.OraclePreparedStatement;
import oracle.jdbc.OracleTypes;
import java.sql.*;
import java.io.IOException;
import java.util.*;

/**
 * Oracle Data Transfer hedef kaydını tek INSERT ile yazar ve gerçek anahtarları RETURNING ile alır.
 * Geçici LOB locator kullanır, batch veya stream bind yapmaz. Hata halinde bütün transaction geri alma sorumluluğu çağırandadır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleInsertWriter {
    private final OracleSession session;
    private String verifiedPlan;
    private KeyMappingStore checkedStore;
    private MappedConflictChecker conflicts;
    /** Yazma oturumunu alır. Oturumun kapatma ve commit sorumluluğunu devralmaz. */
    public OracleInsertWriter(OracleSession session){this.session=Objects.requireNonNull(session);}
    /** Gerçek INSERT sonucunu eşlemeye kaydeder. Hata sonrası otomatik yeniden deneme veya commit yapmaz. */
    public TargetRow insert(TargetRow row,KeyMappingStore store,LobSource lobSource)throws SQLException,IOException {
        var decision=store.scope(row.source());
        if(!Set.of(DecisionAction.INSERT_NEW,DecisionAction.INSERT_PRESERVE).contains(decision.action())||row.action()!=decision.action()||!row.table().equals(store.definition(row.source()).target()))throw new IllegalArgumentException("Kayıt ekleme planın tablo veya eylemiyle uyuşmuyor.");
        if(store.find(row.source())!=null&&store.find(row.source()).state()!=MappingState.ALLOCATED)throw new IllegalStateException("Bu kayıt daha önce yazılmış veya mevcut hedefe bağlanmış.");
        var allocation=store.allocation(row.source()).orElseThrow(()->new IllegalStateException("Kayıt anahtarı tahsis edilmedi."));
        if(!allocation.pendingColumns().equals(row.pendingColumns()))throw new IllegalArgumentException("Kayıt üretilen kolon sözleşmesiyle uyuşmuyor.");
        verifyTarget(store);
        if(checkedStore!=store){conflicts=new MappedConflictChecker(session,store);checkedStore=store;}
        conflicts.requireNoConflicts(row);
        var table=store.table(row.source());var writes=row.writeColumns().stream().sorted().toList();
        var referenceColumns=store.plan().keyRows().get(row.source()).values().keySet();var returnColumns=new TreeSet<>(referenceColumns);returnColumns.addAll(row.pendingColumns());var returns=List.copyOf(returnColumns);
        String target=OracleIdentifier.quote(row.table().owner())+"."+OracleIdentifier.quote(row.table().name());
        String columns=writes.isEmpty()?OracleIdentifier.quote(returns.getFirst()):quoted(writes);
        String parameters=writes.isEmpty()?"DEFAULT":String.join(",",Collections.nCopies(writes.size(),"?"));
        String sql="INSERT INTO "+target+" ("+columns+") VALUES ("+parameters+") RETURNING "+quoted(returns)+" INTO "+String.join(",",Collections.nCopies(returns.size(),"?"));
        try(var statement=session.connection().prepareStatement(sql);var binds=new BindResources()) {
            statement.setQueryTimeout(30);var oracle=statement.unwrap(OraclePreparedStatement.class);var codec=new OracleValueCodec();
            for(int i=0;i<writes.size();i++) {
                String column=writes.get(i);var bind=codec.decode(row.values().get(column),table.columns().get(column),session.connection(),lobSource,store.plan().profile().limits().maxLobBytes());
                binds.values.add(bind);bind.bind(statement,i+1);
            }
            for(int i=0;i<returns.size();i++) {
                var column=table.columns().get(returns.get(i));var type=new OracleCapabilities().supportedType(column).orElseThrow();int position=writes.size()+i+1;
                if(type==OracleType.NCHAR||type==OracleType.NVARCHAR2)oracle.setFormOfUse(position,OraclePreparedStatement.FORM_NCHAR);
                if(Set.of(OracleType.CHAR,OracleType.NCHAR,OracleType.VARCHAR2,OracleType.NVARCHAR2,OracleType.RAW).contains(type))oracle.registerReturnParameter(position,jdbcType(type),Math.max(1,column.dataLength()));
                else oracle.registerReturnParameter(position,jdbcType(type));
            }
            if(statement.executeUpdate()!=1)throw new SQLException("INSERT beklenen tek kaydı yazmadı.");
            var values=new LinkedHashMap<>(row.values());var references=new LinkedHashMap<String,EncodedValue>();
            try(var result=oracle.getReturnResultSet()) {
                if(result==null||!result.next())throw new SQLException("INSERT gerçek anahtarı döndürmedi.");
                for(int i=0;i<returns.size();i++) {
                    String column=returns.get(i);var value=codec.encode(result,i+1,table.columns().get(column));
                    if(!row.pendingColumns().contains(column)&&!KeyMappingStore.canonical(value).equals(KeyMappingStore.canonical(row.referenceValues().get(column))))throw new SQLException("INSERT plan dışındaki referans değerini değiştirdi.");
                    values.put(column,value);if(referenceColumns.contains(column))references.put(column,value);
                }
                if(result.next())throw new SQLException("INSERT birden çok anahtar döndürdü.");
            }
            var keyColumns=store.definition(row.source()).key().columns();var key=new KeyTuple(keyColumns,keyColumns.stream().map(c->{var value=values.get(c);return new OracleValue(value.type(),value.value());}).toList());
            var written=new TargetRow(row.source(),row.table(),row.action(),values,row.writeColumns(),Set.of(),key,references);
            store.record(written.mapping(store.plan().packageId(),MappingState.WRITTEN));return written;
        } catch(SQLException error){throw new SQLException("Kayıt eklenemedi. Oracle kodu: "+error.getErrorCode(),error.getSQLState(),error.getErrorCode());}
    }
    private void verifyTarget(KeyMappingStore store)throws SQLException,IOException {
        if(session.connection().getAutoCommit())throw new IllegalArgumentException("Kayıt ekleme autocommit kapalı oturum gerektirir.");
        if(!store.plan().hash().equals(verifiedPlan)) {
            var current=new OracleMetadataReader().inspect(session,store.plan().profile(),MetadataSide.TARGET);
            if(!new PreviewHashes().metadata(current).equals(store.plan().preview().metadataHash()))throw new IllegalArgumentException("Yazma öncesinde hedef kimliği veya metadata değişti.");verifiedPlan=store.plan().hash();
        }
    }
    private String quoted(List<String> columns){return String.join(",",columns.stream().map(OracleIdentifier::quote).toList());}
    private int jdbcType(OracleType type) {
        return switch(type){case NUMBER->Types.NUMERIC;case VARCHAR2,NVARCHAR2->Types.VARCHAR;case CHAR,NCHAR->Types.CHAR;
            case RAW->Types.VARBINARY;case DATE,TIMESTAMP->Types.TIMESTAMP;case TIMESTAMP_WITH_TIME_ZONE->OracleTypes.TIMESTAMPTZ;default->throw new IllegalArgumentException("LOB kolon referans anahtarı olamaz.");};
    }
    /**
     * Bir bind kapanışı hata verse bile bütün geçici LOB locator kaynaklarını serbest bırakır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class BindResources implements AutoCloseable {
        final List<BindValue> values=new ArrayList<>();
        @Override public void close()throws SQLException {
            SQLException failure=null;
            for(int i=values.size()-1;i>=0;i--)try{values.get(i).close();}catch(SQLException error){if(failure==null)failure=error;else failure.addSuppressed(error);}
            if(failure!=null)throw failure;
        }
    }
}
