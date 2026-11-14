package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.codec.EncodedValue;
import datatransfer.oracle.OracleCapabilities;
import java.util.*;

/**
 * Oracle Data Transfer paket kayıtlarını gerçek kaynak FK ve açık mantıksal ilişkilerle parent kayıtlarına bağlar.
 * Grafikte kaynak kimlikleri tutulur. Parent bulunamaması herhangi bir kaydı kendiliğinden dışlamaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class DependencyGraph {
    private final Set<SourceRowId> rows;
    private final List<RowDependency> edges;
    private final List<DependencyProblem> problems;
    private DependencyGraph(Set<SourceRowId> rows,List<RowDependency> edges,List<DependencyProblem> problems) {
        this.rows=Collections.unmodifiableSet(new LinkedHashSet<>(rows));this.edges=List.copyOf(edges);this.problems=List.copyOf(problems);
    }
    /** Doğrulanmış paketin kaynak metadata ve kayıtlarından yönü child ile başlayan bağımlılıkları çıkarır. */
    public static DependencyGraph build(Profile profile,MetadataSnapshot source,Map<SourceRowId,RowEnvelope> rows) {
        if(source==null||source.side()!=MetadataSide.SOURCE||source.identity()==null||rows.size()>profile.limits().maxRows())throw new IllegalArgumentException("Bağımlılık kaynağı geçersiz.");
        var identity=SourceDatabaseIdentity.from(source.identity());var tables=new HashSet<TableId>();profile.tables().forEach(t->tables.add(t.table()));
        var grouped=new HashMap<TableId,List<RowEnvelope>>();
        for(var entry:rows.entrySet()) {
            var row=entry.getValue();
            if(!entry.getKey().equals(row.id())||!identity.equals(row.id().source())||!tables.contains(row.id().table()))throw new IllegalArgumentException("Bağımlılık kaydı kaynak profilin dışında.");
            grouped.computeIfAbsent(row.id().table(),ignored->new ArrayList<>()).add(row);
        }
        var specifications=new LinkedHashMap<RelationTuple,RelationSpec>();
        for(var table:profile.tables()) {
            var metadata=source.tables().get(table.table());if(metadata==null)throw new IllegalArgumentException("Kaynak tablo metadata bilgisi eksik.");
            for(var constraint:metadata.constraints())if(constraint.type().equals("R")) {
                var tuple=new RelationTuple(table.table(),constraint.referencedTable(),constraint.columns(),constraint.referencedColumns());
                specifications.putIfAbsent(tuple,new RelationSpec(tuple,RelationKind.FOREIGN_KEY,constraint.name()));
            }
        }
        for(var relation:profile.relations())if(relation.kind()==RelationKind.LOGICAL) {
            boolean forward=relation.direction()==RelationDirection.CHILD_TO_PARENT;
            var tuple=new RelationTuple(forward?relation.from():relation.to(),forward?relation.to():relation.from(),
                forward?relation.fromColumns():relation.toColumns(),forward?relation.toColumns():relation.fromColumns());
            specifications.putIfAbsent(tuple,new RelationSpec(tuple,RelationKind.LOGICAL,relation.name()));
        }
        var indexes=new HashMap<ParentTuple,Map<List<OracleValue>,List<SourceRowId>>>();
        var edges=new ArrayList<RowDependency>();var problems=new ArrayList<DependencyProblem>();
        for(var spec:specifications.values()) {
            var relation=spec.tuple();var parentMetadata=source.tables().get(relation.parent());
            Map<List<OracleValue>,List<SourceRowId>> index=Map.of();
            if(parentMetadata!=null) {
                var key=new ParentTuple(relation.parent(),relation.parentColumns());
                index=indexes.computeIfAbsent(key,ignored->index(grouped.getOrDefault(relation.parent(),List.of()),relation.parentColumns(),parentMetadata));
            }
            for(var row:grouped.getOrDefault(relation.child(),List.of())) {
                var values=values(row,relation.childColumns());if(values.stream().anyMatch(v->v.value()==null))continue;
                if(parentMetadata==null){problems.add(new DependencyProblem(row.id(),relation.childColumns(),relation.parent(),"MISSING_PARENT"));continue;}
                var key=normalize(values,relation.parentColumns(),parentMetadata);var found=index.getOrDefault(key,List.of());
                if(found.size()!=1)problems.add(new DependencyProblem(row.id(),relation.childColumns(),relation.parent(),found.isEmpty()?"MISSING_PARENT":"AMBIGUOUS_PARENT"));
                else edges.add(new RowDependency(row.id(),found.getFirst(),relation.childColumns(),relation.parentColumns(),spec.kind(),spec.name()));
            }
        }
        return new DependencyGraph(rows.keySet(),edges,problems);
    }
    /** Grafikteki bütün kaynak kayıtlarını paket sırasıyla verir. */
    public Set<SourceRowId> rows(){return rows;}
    /** Tek bir parent kaydı çözülen ilişkileri verir. */
    public List<RowDependency> edges(){return edges;}
    /** Karara göre engel olabilecek eksik veya belirsiz parent ilişkilerini verir. */
    public List<DependencyProblem> problems(){return problems;}
    private static Map<List<OracleValue>,List<SourceRowId>> index(List<RowEnvelope> rows,List<String> columns,TableMetadata metadata) {
        var result=new HashMap<List<OracleValue>,List<SourceRowId>>();
        for(var row:rows) {
            var values=values(row,columns);if(values.stream().anyMatch(v->v.value()==null))continue;
            var key=normalize(values,columns,metadata);var found=result.computeIfAbsent(key,ignored->new ArrayList<>());
            if(found.size()<2)found.add(row.id());
        }
        return result;
    }
    private static List<EncodedValue> values(RowEnvelope row,List<String> columns) {
        var result=new ArrayList<EncodedValue>();
        for(String column:columns) {
            var value=row.values().get(column);if(value==null||value.lob()!=null)throw new IllegalArgumentException("Bağımlılık kolonunun skaler değeri eksik.");result.add(value);
        }
        return result;
    }
    private static List<OracleValue> normalize(List<EncodedValue> values,List<String> columns,TableMetadata parent) {
        var result=new ArrayList<OracleValue>();var capabilities=new OracleCapabilities();
        for(int i=0;i<values.size();i++) {
            var value=values.get(i);var column=parent.columns().get(columns.get(i));
            if(column==null||capabilities.supportedType(column).orElse(null)!=value.type())throw new IllegalArgumentException("Bağımlılık kolon tipleri uyuşmuyor.");
            if(Set.of(OracleType.CHAR,OracleType.NCHAR,OracleType.VARCHAR2,OracleType.NVARCHAR2).contains(value.type())&&column.collation()!=null
                &&!Set.of("BINARY","USING_NLS_COMP","USING_NLS_SORT","USING_NLS_SORT_CS").contains(column.collation()))throw new IllegalArgumentException("Kaynak ilişki collation kuralı çevrimdışı eşleme için doğrulanmadı.");
            String text=value.value();
            if(text!=null&&(value.type()==OracleType.CHAR||value.type()==OracleType.NCHAR)) {
                int end=text.length();while(end>0&&text.charAt(end-1)==' ')end--;text=end==0?" ":text.substring(0,end);
            }
            result.add(new OracleValue(value.type(),text));
        }
        return List.copyOf(result);
    }
    @Override public String toString(){return "DependencyGraph[rowCount="+rows.size()+", edgeCount="+edges.size()+", problemCount="+problems.size()+"]";}
    /**
     * Aynı kolon bağımlılığının fiziksel ve mantıksal tanımlarını tekilleştirir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record RelationTuple(TableId child,TableId parent,List<String> childColumns,List<String> parentColumns) {
        RelationTuple {
            Objects.requireNonNull(child);Objects.requireNonNull(parent);childColumns=List.copyOf(childColumns);parentColumns=List.copyOf(parentColumns);
            if(childColumns.isEmpty()||childColumns.size()!=parentColumns.size())throw new IllegalArgumentException("Kaynak ilişki kolonları tutarsız.");
        }
    }
    /**
     * Tekilleştirilmiş ilişkinin adını ve türünü korur.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record RelationSpec(RelationTuple tuple,RelationKind kind,String name){}
    /**
     * Aynı parent tuple indeksini farklı child tablolar arasında paylaşır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record ParentTuple(TableId table,List<String> columns){}
}
