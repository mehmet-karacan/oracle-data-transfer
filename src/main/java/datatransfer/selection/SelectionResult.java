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
    /** Okuyucuyu kapatır. Kaynak oturumun yaşam süresi çağırana aittir. */
    @Override public void close() { if(!closed){closed=true;reader.close();} }
    private void requireOpen() { if(closed)throw new IllegalStateException("Seçim sonucu kapalı veya geçersiz."); }
}
