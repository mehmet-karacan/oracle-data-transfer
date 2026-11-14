package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.codec.*;
import datatransfer.decision.*;
import java.util.*;

/**
 * Oracle Data Transfer eşlemelerini tek paket ve karar planı kapsamında bellekte tutar.
 * Kalıcı journal değildir. Aynı kaynak veya hedef anahtarının başka bir kayda atanmasını reddeder.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class KeyMappingStore {
    private final ExecutionPlan plan;private final boolean readOnly;
    private final Map<TableId,TableProfile> definitions=new HashMap<>();
    private final Map<SourceRowId,AllocationResult> allocations=new LinkedHashMap<>();
    private final Map<SourceRowId,KeyMapping> mappings=new LinkedHashMap<>();
    private final Map<UniqueTuple,SourceRowId> occupied=new HashMap<>();
    /** Değişmez planı eşleme kapsamı olarak alır. Veritabanına veya dosyaya yazmaz. */
    public KeyMappingStore(ExecutionPlan plan){this(plan,false);}
    private KeyMappingStore(ExecutionPlan plan,boolean readOnly){this.plan=Objects.requireNonNull(plan);this.readOnly=readOnly;plan.profile().tables().forEach(t->definitions.put(t.table(),t));}
    /** Ayrılmış değerleri ve eşlemeleri sonraki değişikliklerden bağımsız, salt okunur bir kopyaya sabitler. */
    public KeyMappingStore readOnlySnapshot() {
        var copy=new KeyMappingStore(plan,true);copy.allocations.putAll(allocations);copy.mappings.putAll(mappings);copy.occupied.putAll(occupied);return copy;
    }
    /** Başka paket, hedef veya karar sürümünün eşleme deposunu kullanmasını engeller. */
    public void requirePlan(ExecutionPlan current) {
        if(!plan.hash().equals(current.hash())||!plan.packageId().equals(current.packageId())||!plan.preview().target().identity().equals(current.preview().target().identity()))throw new IllegalArgumentException("Eşleme deposu başka bir plana ait.");
    }
    /** Kaynağın tamamlanmış eşlemesini verir. Henüz çözülememiş kaydı varsaymaz. */
    public KeyMapping require(SourceRowId source){scope(source);var result=mappings.get(source);if(result==null)throw new IllegalStateException("Kaydın hedef eşlemesi henüz çözülmedi.");return result;}
    /** Eşlemelerin değiştirilemeyen anlık görüntüsünü verir. */
    public Map<SourceRowId,KeyMapping> snapshot(){return Collections.unmodifiableMap(new LinkedHashMap<>(mappings));}
    /** Tahsis sonucunu varsa döndürür. Aynı kayıtta yeniden sequence tüketilmesini önlemek için kullanılır. */
    public Optional<AllocationResult> allocation(SourceRowId source){scope(source);return Optional.ofNullable(allocations.get(source));}
    /** Bilinen eşlemeyi kopya üretmeden verir. Yazıcının aynı kaydı ikinci kez işlemesini engellemekte kullanılır. */
    public Optional<KeyMapping> mapping(SourceRowId source){scope(source);return Optional.ofNullable(mappings.get(source));}
    /** Doğrulanmış eşlemeyi kaydeder. Ayrılmış eşleme yalnız aynı değerlerle WRITTEN durumuna ilerleyebilir. */
    public void record(KeyMapping mapping) {
        requireWritable();
        var decision=scope(mapping.source());var definition=definition(mapping.source());var table=table(mapping.source());
        if(!mapping.packageId().equals(plan.packageId())||mapping.action()!=decision.action()||!mapping.target().table().equals(definition.target())
            ||!mapping.target().key().columns().equals(definition.key().columns())||!mapping.referenceValues().keySet().equals(plan.keyRows().get(mapping.source()).values().keySet()))throw new IllegalArgumentException("Eşleme paket veya tablo kapsamıyla uyuşmuyor.");
        var allocation=allocations.get(mapping.source());if(allocation==null)throw new IllegalStateException("Eşleme için bağımsız anahtar tahsisi eksik.");
        if(!allocation.pendingColumns().isEmpty()&&mapping.state()!=MappingState.WRITTEN)throw new IllegalArgumentException("Üretilen anahtar gerçek INSERT sonucu olmadan eşlenemez.");
        for(var entry:allocation.values().entrySet())if(!canonical(entry.getValue()).equals(canonical(mapping.referenceValues().get(entry.getKey()))))throw new IllegalArgumentException("Eşleme ayrılmış anahtar değerini değiştiremez.");
        if(decision.action()==DecisionAction.SKIP_REUSE) {
            if(mapping.state()!=MappingState.REUSED||!mapping.target().equals(decision.target()))throw new IllegalArgumentException("Mevcut kayıt eşlemesi değiştirilemez.");
        } else if(mapping.state()==MappingState.REUSED||decision.action()==DecisionAction.UPDATE&&!mapping.target().equals(decision.target()))throw new IllegalArgumentException("Eşleme eylemi veya mevcut hedef değişti.");
        if(decision.action()==DecisionAction.SKIP_REUSE||decision.action()==DecisionAction.UPDATE) {
            var existing=plan.matches().get(mapping.source()).candidates().getFirst().preimage();
            for(var entry:mapping.referenceValues().entrySet())if((decision.action()==DecisionAction.SKIP_REUSE||!decision.updateColumns().contains(entry.getKey()))
                &&!canonical(entry.getValue()).equals(canonical(existing.get(entry.getKey()))))throw new IllegalArgumentException("Mevcut hedefin korunacak referans değeri değiştirilemez.");
        }
        for(var entry:mapping.referenceValues().entrySet()) {
            var column=table.columns().get(entry.getKey());
            try(var ignored=new OracleValueCodec().decode(entry.getValue(),column)){}catch(java.sql.SQLException error){throw new IllegalArgumentException("Eşleme değeri çözülemedi.");}
        }
        var previous=mappings.get(mapping.source());
        if(previous!=null) {
            if(previous.equals(mapping))return;
            // Tablo ve anahtar kolon kapsamı yukarıda doğrulanmıştır. Oracle'ın CHAR dolgusu yeni kimlik sayılmaz.
            if(previous.state()!=MappingState.ALLOCATED||mapping.state()!=MappingState.WRITTEN
                ||previous.referenceValues().entrySet().stream().anyMatch(e->!canonical(e.getValue()).equals(canonical(mapping.referenceValues().get(e.getKey())))))throw new IllegalStateException("Kayıt anahtarı veya eşleme durumu yeniden atanamaz.");
        }
        var tuples=new LinkedHashSet<List<String>>();table.constraints().stream().filter(c->c.enabled()&&Set.of("P","U").contains(c.type())).forEach(c->tuples.add(c.columns()));
        table.indexes().stream().filter(IndexMetadata::unique).forEach(i->tuples.add(i.columns()));var claims=new ArrayList<UniqueTuple>();
        for(var columns:tuples) {
            var values=columns.stream().map(c->canonical(mapping.referenceValues().get(c))).toList();
            if(values.stream().allMatch(v->v.value()==null))continue;
            var tuple=new UniqueTuple(table.table(),columns,values);var other=occupied.get(tuple);
            if(other!=null&&!other.equals(mapping.source()))throw new IllegalArgumentException("İki kaynak kayıt aynı hedef unique anahtarına yöneliyor.");claims.add(tuple);
        }
        claims.forEach(tuple->occupied.put(tuple,mapping.source()));mappings.put(mapping.source(),mapping);
    }
    ExecutionPlan plan(){return plan;}
    RowDecision scope(SourceRowId source) {
        var decision=plan.rows().get(source);
        if(decision==null||decision.action()==DecisionAction.SKIP_EXCLUDE)throw new IllegalArgumentException("Kaynak kayıt aktif eşleme kapsamı dışında.");return decision;
    }
    TableProfile definition(SourceRowId source){scope(source);return definitions.get(source.table());}
    TableMetadata table(SourceRowId source){return plan.preview().target().tables().get(definition(source).target());}
    void allocate(AllocationResult allocation) {
        requireWritable();
        scope(allocation.source());var previous=allocations.putIfAbsent(allocation.source(),allocation);
        if(previous!=null&&!previous.equals(allocation))throw new IllegalStateException("Kaydın bağımsız anahtarı yeniden ayrılamaz.");
    }
    void requireWritable(){if(readOnly)throw new IllegalStateException("Sabitlenmiş anahtar eşlemesi değiştirilemez.");}
    KeyMapping find(SourceRowId source){return mappings.get(source);}
    static OracleValue canonical(EncodedValue value) {
        if(value==null||value.lob()!=null)throw new IllegalArgumentException("Referans değeri eksik veya skaler değil.");String text=value.value();
        if(text!=null&&(value.type()==OracleType.CHAR||value.type()==OracleType.NCHAR)){int end=text.length();while(end>0&&text.charAt(end-1)==' ')end--;text=end==0?" ":text.substring(0,end);}
        return new OracleValue(value.type(),text);
    }
    /**
     * Hedefte aynı unique değer grubunu kullanan farklı kaynakları bulur.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record UniqueTuple(TableId table,List<String> columns,List<OracleValue> values){}
}
