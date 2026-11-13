package datatransfer.selection;

import datatransfer.model.*;
import datatransfer.oracle.*;
import java.sql.SQLException;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Oracle Data Transfer başlangıç kayıtlarını ve açık ilişki yollarını aynı SCN ile seçer.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class SelectionPlanner {
    /** Doğrulanmış kaynak metadata ile seçim yapar. Hata varsa kısmi sonuç döndürmez. */
    public SelectionResult select(OracleSession source,Profile profile,MetadataSnapshot metadata) throws SQLException {
        if(metadata==null||metadata.side()!=MetadataSide.SOURCE||!new OracleCapabilities().check(metadata,profile).supported())
            throw new IllegalArgumentException("Seçim için doğrulanmış kaynak metadata gereklidir.");
        var metadataReader=new OracleMetadataReader();
        requireSameMetadata(metadata,metadataReader.inspect(source,profile));
        var reader=OracleSnapshotReader.open(source);
        try {
            var context=new Context(profile,metadata,reader);
            var relations=new HashMap<String,Relation>();profile.relations().forEach(r->relations.put(r.name(),r));
            var traces=new ArrayList<SelectionTrace>();
            for(int rootIndex=0;rootIndex<profile.roots().size();rootIndex++) {
                var root=profile.roots().get(rootIndex);
                var rootRows=context.query(root.table(),root.filters());
                traces.add(new SelectionTrace(rootIndex,List.of(),rootRows.size()));
                for(var path:root.relationPaths()) {
                    var steps=path.stream().map(relations::get).toList();
                    var reached=new RelationWalker().walk(context,rootRows,steps);
                    traces.add(new SelectionTrace(rootIndex,path,reached.size()));
                }
            }
            requireSameMetadata(metadata,metadataReader.inspect(source,profile));
            return new SelectionResult(profile,metadata,reader,context.selected,traces,context.retainedBytes);
        } catch(SQLException|RuntimeException|Error error) { reader.close();throw error; }
    }

    private void requireSameMetadata(MetadataSnapshot expected,MetadataSnapshot actual) {
        if(!expected.identity().equals(actual.identity())||!expected.tables().equals(actual.tables())||!actual.issues().isEmpty())
            throw new IllegalArgumentException("Kaynak metadata veya oturum kimliği değişti. Profili yeniden doğrulayın.");
    }

    /**
     * Dolaşım sorgularının ortak tekilleştirme ve boyut hesabını yönetir.
     * Her sorgunun yerel sonuç kümesi global seçimden ayrı tutulur.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    static final class Context {
        final Map<SourceRowId,SelectedRow> selected=new LinkedHashMap<>();
        private final Profile profile;
        private final MetadataSnapshot metadata;
        private final OracleSnapshotReader reader;
        private final SourceDatabaseIdentity identity;
        private final Map<TableId,TableProfile> definitions=new HashMap<>();
        private final Map<TableId,List<String>> projections=new HashMap<>();
        private final OracleScalarReader scalar=new OracleScalarReader();
        private final OracleCapabilities capabilities=new OracleCapabilities();
        private final ObjectMapper json=new ObjectMapper();
        long retainedBytes;

        Context(Profile profile,MetadataSnapshot metadata,OracleSnapshotReader reader) {
            this.profile=profile;this.metadata=metadata;this.reader=reader;
            identity=SourceDatabaseIdentity.from(metadata.identity());
            for(var table:profile.tables()) {
                definitions.put(table.table(),table);
                var columns=new LinkedHashSet<>(table.key().columns());
                for(var relation:profile.relations()) {
                    if(relation.from().equals(table.table()))columns.addAll(relation.fromColumns());
                    if(relation.to().equals(table.table()))columns.addAll(relation.toColumns());
                }
                projections.put(table.table(),List.copyOf(columns));
            }
        }

        Map<SourceRowId,SelectedRow> query(TableId table,List<FilterPredicate> filters) throws SQLException {
            var result=new LinkedHashMap<SourceRowId,SelectedRow>();
            var columns=projections.get(table);
            var tableMetadata=metadata.tables().get(table);
            reader.read(tableMetadata,columns,filters,profile.limits().maxRows(),row->{
                var values=new LinkedHashMap<String,OracleValue>();
                for(int i=0;i<columns.size();i++) {
                    String name=columns.get(i);
                    var type=capabilities.supportedType(tableMetadata.columns().get(name)).orElseThrow();
                    values.put(name,scalar.read(row,i+1,type));
                }
                var keyColumns=definitions.get(table).key().columns();
                var key=new KeyTuple(keyColumns,keyColumns.stream().map(values::get).toList());
                var id=new SourceRowId(identity,table,key);
                var candidate=new SelectedRow(id,values);
                var existing=selected.get(id);
                if(existing==null) {
                    if(selected.size()>=profile.limits().maxRows())throw new SelectionReadException("Toplam tekil kayıt sınırı aşıldı.",0);
                    long rowBytes;
                    try { rowBytes=json.writeValueAsBytes(candidate).length; }
                    catch(com.fasterxml.jackson.core.JsonProcessingException error) { throw new SelectionReadException("Seçim anahtarları kodlanamadı.",0); }
                    if(rowBytes>profile.limits().maxRowBytes()||rowBytes>profile.limits().maxUncompressedBytes()-retainedBytes)
                        throw new SelectionReadException("Seçim anahtarlarının boyut sınırı aşıldı.",0);
                    retainedBytes+=rowBytes;selected.put(id,candidate);existing=candidate;
                } else if(!existing.equals(candidate))throw new SelectionReadException("Aynı SCN içinde anahtarın değerleri değişti.",0);
                result.put(id,existing);
            });
            return result;
        }
    }
}
