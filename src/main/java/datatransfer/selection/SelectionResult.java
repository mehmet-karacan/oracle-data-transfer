package datatransfer.selection;

import datatransfer.model.*;
import datatransfer.oracle.*;
import java.util.*;
import java.sql.SQLException;

/**
 * Tamamlanan seçimin kayıt kimliklerini ve aynı SCN üzerinden payload okuma ömrünü yönetir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class SelectionResult implements AutoCloseable {
    private final Profile profile;
    private final MetadataSnapshot metadata;
    private final OracleSnapshotReader reader;
    private final Map<SourceRowId,SelectedRow> rows;
    private final List<SelectionTrace> traces;
    private final long retainedBytes;
    private boolean closed;

    SelectionResult(Profile profile,MetadataSnapshot metadata,OracleSnapshotReader reader,Map<SourceRowId,SelectedRow> rows,List<SelectionTrace> traces,long retainedBytes) {
        this.profile=profile;this.metadata=metadata;this.reader=reader;
        this.rows=Collections.unmodifiableMap(new LinkedHashMap<>(rows));this.traces=List.copyOf(traces);this.retainedBytes=retainedBytes;
    }
    /** Tekilleştirilmiş seçili kayıtları döndürür. */
    public Map<SourceRowId,SelectedRow> rows() { requireOpen();return rows; }
    /** Seçimin kaynak SCN değerini verir. */
    public long scn() { requireOpen();return reader.scn(); }
    /** Tamamlanan izinli yolları döndürür. */
    public List<SelectionTrace> traces() { requireOpen();return traces; }
    /** Bellekte tutulan anahtar projeksiyonlarının JSON bayt hesabını verir. Payload boyutu değildir. */
    public long retainedBytes() { requireOpen();return retainedBytes; }
    /** Payload kodlayıcısına seçimde doğrulanmış profil sözleşmesini verir. */
    public Profile profile() { requireOpen();return profile; }
    /** Kaynak tablo tiplerini ve kimliğini payload kodlayıcısına verir. */
    public MetadataSnapshot metadata() { requireOpen();return metadata; }
    /** Son payload satırından sonra kaynak kimliğini ve tablo metadata bilgilerini tekrar doğrular. */
    public void verifySourceMetadata()throws SQLException {
        requireOpen();
        try{reader.verifyMetadata(metadata,profile);}catch(SQLException|RuntimeException|Error error){close();throw error;}
    }
    /** Seçilmiş bir kaydın dahil edilen kolonlarını aynı SCN ile okur. */
    public void readRow(SourceRowId row,List<String> columns,OracleSnapshotReader.RowConsumer consumer) throws SQLException {
        requireOpen();
        if(!rows.containsKey(row))throw new IllegalArgumentException("Kayıt tamamlanan seçimde bulunmuyor.");
        var definition=profile.tables().stream().filter(t->t.table().equals(row.table())).findFirst().orElseThrow();
        var included=definition.columns().stream().filter(ColumnRule::included).map(ColumnRule::name).toList();
        if(columns==null||!included.containsAll(columns))throw new IllegalArgumentException("Payload kolonu profil kapsamı dışında.");
        var filters=new ArrayList<FilterPredicate>();
        for(int i=0;i<row.key().columns().size();i++)filters.add(new FilterPredicate(row.key().columns().get(i),FilterOperator.EQ,List.of(row.key().values().get(i))));
        try {
            long count=reader.read(metadata.tables().get(row.table()),columns,filters,1,consumer);
            if(count!=1)throw new SelectionReadException("Seçili kayıt aynı SCN üzerinde okunamadı.",0);
        } catch(SQLException|RuntimeException|Error error) { close();throw error; }
    }
    /** Aynı tablonun sınırlı anahtar grubunu okur. Kolonlar anahtarı içermelidir. Her kaydı yalnız bir kez teslim eder. */
    public void readRows(List<SourceRowId> batch,List<String> columns,KeyedRowConsumer consumer)throws SQLException {
        requireOpen();Objects.requireNonNull(consumer);
        if(batch==null||batch.isEmpty()||batch.size()>OracleSnapshotReader.MAX_KEY_BATCH||batch.stream().anyMatch(id->id==null||!rows.containsKey(id))
            ||new HashSet<>(batch).size()!=batch.size())throw new IllegalArgumentException("Kayıt grubu tamamlanan seçime ait değil.");
        var first=batch.getFirst();var definition=profile.tables().stream().filter(t->t.table().equals(first.table())).findFirst().orElseThrow();
        if(batch.stream().anyMatch(id->!id.table().equals(first.table())||!id.source().equals(first.source())||!id.key().columns().equals(definition.key().columns())))throw new IllegalArgumentException("Kayıt grubu aynı kaynak tablo ve anahtara ait olmalıdır.");
        var included=definition.columns().stream().filter(ColumnRule::included).map(ColumnRule::name).toList();
        if(columns==null||!included.containsAll(columns)||!columns.containsAll(definition.key().columns()))throw new IllegalArgumentException("Payload grubu kolonları anahtarı veya profil kapsamını karşılamıyor.");
        var expected=new HashSet<>(batch);var seen=new HashSet<SourceRowId>();var table=metadata.tables().get(first.table());
        var scalar=new OracleScalarReader();var capabilities=new OracleCapabilities();
        try {
            long count=reader.readKeys(table,columns,batch.stream().map(SourceRowId::key).toList(),result->{
                var values=new ArrayList<OracleValue>();
                for(String name:definition.key().columns())values.add(scalar.read(result,columns.indexOf(name)+1,capabilities.supportedType(table.columns().get(name)).orElseThrow()));
                var id=new SourceRowId(first.source(),first.table(),new KeyTuple(definition.key().columns(),values));
                if(!expected.contains(id)||!seen.add(id))throw new SelectionReadException("Anahtar grubu beklenmeyen veya yinelenen kayıt döndürdü.",0);
                consumer.accept(id,result);
            });
            if(count!=batch.size()||!seen.equals(expected))throw new SelectionReadException("Seçili anahtar grubu aynı SCN üzerinde tam okunamadı.",0);
        }catch(SQLException|RuntimeException|Error error){close();throw error;}
    }
    /** Okuyucuyu kapatır. Kaynak oturumun yaşam süresi çağırana aittir. */
    @Override public void close() { if(!closed){closed=true;reader.close();} }
    private void requireOpen() { if(closed)throw new IllegalStateException("Seçim sonucu kapalı veya geçersiz."); }
    /**
     * Grubun doğrulanmış kaynak kimliğini ve yalnız çağrı süresince geçerli JDBC satırını tüketir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    @FunctionalInterface public interface KeyedRowConsumer {
        /** Seçilmiş tek kaydı işler. Hata bütün grubu geçersiz kılar. */
        void accept(SourceRowId id,java.sql.ResultSet row)throws SQLException;
    }
}
