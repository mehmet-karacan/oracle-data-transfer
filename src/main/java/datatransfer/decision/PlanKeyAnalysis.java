package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.codec.EncodedValue;
import datatransfer.conflict.*;
import datatransfer.profile.ValidationIssue;
import java.util.*;

/**
 * Oracle Data Transfer planındaki bilinen anahtarları ve henüz üretilecek değerleri sembolik olarak karşılaştırır.
 * Sequence tüketmez. Farklı üretim sembolleri gerçek veritabanında çakışmayacaklarının kanıtı değildir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class PlanKeyAnalysis {
    Map<SourceRowId,Set<String>> analyze(Map<SourceRowId,RowEnvelope> rows,Map<SourceRowId,RowDecision> decisions,Map<SourceRowId,MatchResolution> matches,
            Map<TableId,TableProfile> definitions,MetadataSnapshot target,DependencyGraph graph,List<ValidationIssue> issues) {
        var symbols=new LinkedHashMap<SourceRowId,Map<String,Atom>>();var generated=new HashMap<SourceRowId,Set<String>>();
        long columns=0;
        for(var row:rows.values()) {
            var decision=decisions.get(row.id());var definition=definitions.get(row.id().table());var table=target.tables().get(definition.target());
            var values=new LinkedHashMap<String,Atom>();Map<String,EncodedValue> existing=Map.of();
            if(decision.action()==DecisionAction.SKIP_REUSE||decision.action()==DecisionAction.UPDATE)existing=matches.get(row.id()).candidates().getFirst().preimage();
            for(var entry:row.values().entrySet()) {
                var value=existing.isEmpty()||decision.action()==DecisionAction.UPDATE&&decision.updateColumns().contains(entry.getKey())?entry.getValue():existing.get(entry.getKey());
                values.put(entry.getKey(),new Atom(canonical(value,table.columns().get(entry.getKey())),null,null));
            }
            var allocated=new HashSet<String>();
            if(decision.action()==DecisionAction.INSERT_NEW||decision.action()==DecisionAction.INSERT_PRESERVE)allocated.addAll(datatransfer.oracle.OracleGeneratedColumns.forInsert(definition,table));
            if(decision.action()==DecisionAction.INSERT_NEW) {
                if(definition.idStrategy().type()==IdStrategyType.SEQUENCE)allocated.addAll(definition.key().columns());
                if(definition.idStrategy().type()==IdStrategyType.IDENTITY_OR_TRIGGER)for(String name:definition.key().columns()) {
                    if(table.columns().get(name).identity()||table.triggers().stream().anyMatch(t->t.enabled()&&t.writtenColumns().contains(name)))allocated.add(name);
                }
            }
            for(String name:allocated)if(values.containsKey(name))values.put(name,new Atom(null,row.id(),name));
            symbols.put(row.id(),values);generated.put(row.id(),allocated);columns+=values.size();
        }
        var outgoing=new HashMap<SourceRowId,List<RowDependency>>();
        for(var edge:graph.edges())if(DependencyValidator.needsParent(decisions.get(edge.child()),edge.childColumns()))outgoing.computeIfAbsent(edge.parent(),ignored->new ArrayList<>()).add(edge);
        var contributions=new HashMap<ColumnId,LinkedHashMap<ColumnId,Atom>>();
        var queue=new ArrayDeque<>(rows.keySet());var queued=new HashSet<>(rows.keySet());long changes=0,limit=columns*4+graph.edges().size()+1L;
        while(!queue.isEmpty()) {
            var parent=queue.removeFirst();queued.remove(parent);
            for(var edge:outgoing.getOrDefault(parent,List.of()))for(int i=0;i<edge.childColumns().size();i++) {
                String childColumn=edge.childColumns().get(i),parentColumn=edge.parentColumns().get(i);var value=symbols.get(parent).get(parentColumn);
                if(value==null)throw new IllegalArgumentException("Parent anahtar projeksiyonu eksik.");
                if(value.known()!=null&&value.known().value()==null){issue(issues,"MAPPED_PARENT_KEY_NULL","Hedef parent anahtarındaki NULL değeri ilişkiyi koruyamaz.");continue;}
                if(generated.get(edge.child()).contains(childColumn)&&!symbols.get(edge.child()).get(childColumn).equals(value)) {
                    issue(issues,"GENERATED_REFERENCE_COLUMN","Aynı kolon için bağımsız ID üretimi ve parent anahtarı eşlemesi tanımlanamaz.");continue;
                }
                var inputs=contributions.computeIfAbsent(new ColumnId(edge.child(),childColumn),ignored->new LinkedHashMap<>());
                inputs.put(new ColumnId(parent,parentColumn),value);var chosen=inputs.values().iterator().next();
                var previous=symbols.get(edge.child()).put(childColumn,chosen);
                if(!chosen.equals(previous)) {
                    if(++changes>limit){issue(issues,"UNRESOLVED_KEY_PROPAGATION","Anahtar bağımlılıkları kararlı bir eşlemeye ulaşmadı.");return Map.of();}
                    if(queued.add(edge.child()))queue.addLast(edge.child());
                }
            }
        }
        for(var inputs:contributions.values())if(new HashSet<>(inputs.values()).size()>1)issue(issues,"CONFLICTING_REFERENCE_MAPPING","Bir kolon farklı parent anahtarlarına dönüştürülmek isteniyor.");
        var changed=new LinkedHashMap<SourceRowId,Set<String>>();
        for(var row:rows.values()) {
            var decision=decisions.get(row.id());var definition=definitions.get(row.id().table());var table=target.tables().get(definition.target());var names=new HashSet<String>();
            for(var entry:row.values().entrySet()) {
                var symbol=symbols.get(row.id()).get(entry.getKey());
                if(symbol.known()==null||!symbol.known().equals(canonical(entry.getValue(),table.columns().get(entry.getKey()))))names.add(entry.getKey());
            }
            changed.put(row.id(),Set.copyOf(names));
            if(decision.action()==DecisionAction.INSERT_NEW) {
                if(Collections.disjoint(names,definition.key().columns()))issue(issues,"NEW_KEY_UNRESOLVED","Yeni kayıt için değişecek bir anahtar parçası tanımlanmadı.");
            }
            if(decision.action()==DecisionAction.INSERT_NEW||decision.action()==DecisionAction.INSERT_PRESERVE) {
                if(matches.get(row.id()).candidates().stream().anyMatch(c->Collections.disjoint(names,c.rule().columns())))issue(issues,decision.action()==DecisionAction.INSERT_PRESERVE?"PRESERVE_COLLISION":"UNIQUE_COLLISION","Kayıt ekleme kararı değişmeyen unique alan çakışmasını çözmüyor.");
            }
        }
        var occupied=new HashMap<UniqueValue,SourceRowId>();
        for(var row:rows.values()) {
            if(decisions.get(row.id()).action()==DecisionAction.SKIP_EXCLUDE)continue;
            var table=target.tables().get(definitions.get(row.id().table()).target());var tuples=new LinkedHashSet<List<String>>();
            table.constraints().stream().filter(c->c.enabled()&&Set.of("P","U").contains(c.type())).forEach(c->tuples.add(c.columns()));
            table.indexes().stream().filter(IndexMetadata::unique).forEach(i->tuples.add(i.columns()));
            for(var tuple:tuples) {
                var values=tuple.stream().map(symbols.get(row.id())::get).toList();
                if(values.stream().anyMatch(Objects::isNull))throw new IllegalArgumentException("Unique anahtar projeksiyonu eksik.");
                if(values.stream().allMatch(v->v.known()!=null&&v.known().value()==null))continue;
                var previous=occupied.putIfAbsent(new UniqueValue(table.table(),tuple,values),row.id());
                if(previous!=null&&!previous.equals(row.id()))issue(issues,"INCOMING_UNIQUE_COLLISION","Planlanan iki kayıt aynı hedef unique tuple değerine yöneliyor.");
            }
        }
        return Collections.unmodifiableMap(changed);
    }
    private OracleValue canonical(EncodedValue value,ColumnMetadata column) {
        if(value==null||value.lob()!=null||column==null)throw new IllegalArgumentException("Anahtar karşılaştırma değeri eksik.");
        if(Set.of(OracleType.CHAR,OracleType.NCHAR,OracleType.VARCHAR2,OracleType.NVARCHAR2).contains(value.type())&&column.collation()!=null
            &&!Set.of("BINARY","USING_NLS_COMP","USING_NLS_SORT","USING_NLS_SORT_CS").contains(column.collation()))throw new IllegalArgumentException("Anahtar collation kuralı çevrimdışı karşılaştırma için doğrulanmadı.");
        String text=value.value();
        if(text!=null&&(value.type()==OracleType.CHAR||value.type()==OracleType.NCHAR)){int end=text.length();while(end>0&&text.charAt(end-1)==' ')end--;text=end==0?" ":text.substring(0,end);}
        return new OracleValue(value.type(),text);
    }
    private void issue(List<ValidationIssue> issues,String code,String message){if(issues.stream().noneMatch(i->i.code().equals(code)))issues.add(new ValidationIssue(code,"$.rows",message));}
    /**
     * Bilinen Oracle değerini veya tek kaydın henüz üretilecek anahtar sembolünü temsil eder.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Atom(OracleValue known,SourceRowId generatedBy,String column){}
    /**
     * İlişki dönüşümünün yazacağı kayıt kolonunu tanımlar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record ColumnId(SourceRowId row,String column){}
    /**
     * Aynı hedef unique tuple'a yönelen plan kayıtlarını karşılaştırır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record UniqueValue(TableId table,List<String> columns,List<Atom> values){}
}
