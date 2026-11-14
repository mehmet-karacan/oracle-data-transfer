package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.codec.*;
import datatransfer.decision.*;
import java.util.*;

/**
 * Oracle Data Transfer kaynak değerlerini planın gerçek hedef anahtarlarıyla dönüştürür.
 * Parent FK parçalarını kolon bağımlılıklarıyla çözer. Kaynak payload üzerinde değişiklik yapmaz.
 * Bir aktarım oturumunda tek iş parçacığıyla kullanılır ve çözülen kolonları bellekte yeniden kullanır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ReferenceRewriter {
    private KeyMappingStore activeStore;
    private Resolution resolution;
    /** Tam paket kaydını hedef değerlerine çevirir. Eksik tahsis veya bekleyen parent anahtarını reddeder. */
    public TargetRow rewrite(RowEnvelope source,KeyMappingStore store) {
        var decision=store.scope(source.id());var definition=store.definition(source.id());var allocation=store.allocation(source.id()).orElseThrow(()->new IllegalStateException("Kayıt anahtarı henüz ayrılmadı."));
        var included=new LinkedHashSet<String>();definition.columns().stream().filter(ColumnRule::included).forEach(c->included.add(c.name()));
        if(!source.values().keySet().equals(included))throw new IllegalArgumentException("Referans dönüşümü tam paket kaydı gerektirir.");
        for(var entry:store.plan().keyRows().get(source.id()).values().entrySet())if(!entry.getValue().equals(source.values().get(entry.getKey())))throw new IllegalArgumentException("Kaynak ilişki değeri karar planından farklı.");
        var values=new LinkedHashMap<String,EncodedValue>();var writes=new LinkedHashSet<String>();
        boolean existing=decision.action()==DecisionAction.UPDATE||decision.action()==DecisionAction.SKIP_REUSE;
        if(existing) {
            values.putAll(store.plan().matches().get(source.id()).candidates().getFirst().preimage());
            if(decision.action()==DecisionAction.UPDATE){writes.addAll(decision.updateColumns());writes.forEach(c->values.put(c,source.values().get(c)));}
        } else {values.putAll(source.values());writes.addAll(included);}
        if(activeStore!=store){activeStore=store;resolution=new Resolution(store);}
        var references=new LinkedHashMap<String,EncodedValue>();
        for(String column:store.plan().keyRows().get(source.id()).values().keySet()) {
            if(allocation.pendingColumns().contains(column))continue;
            var value=resolution.resolve(new Column(source.id(),column));values.put(column,value);references.put(column,value);
        }
        for(String column:allocation.pendingColumns()){values.remove(column);writes.remove(column);}
        KeyTuple key=null;
        if(Collections.disjoint(allocation.pendingColumns(),definition.key().columns())) {
            key=new KeyTuple(definition.key().columns(),definition.key().columns().stream().map(c->{var value=values.get(c);return new OracleValue(value.type(),value.value());}).toList());
            if(decision.action()==DecisionAction.INSERT_PRESERVE&&!sameKey(key,source.id().key()))throw new IllegalArgumentException("Kaynak anahtarı koruma kararı FK dönüşümüyle değişiyor.");
        }
        return new TargetRow(source.id(),definition.target(),decision.action(),values,writes,allocation.pendingColumns(),key,references);
    }
    private boolean sameKey(KeyTuple first,KeyTuple second) {
        if(!first.columns().equals(second.columns()))return false;
        for(int i=0;i<first.values().size();i++) {
            var a=first.values().get(i);var b=second.values().get(i);
            if(!KeyMappingStore.canonical(new EncodedValue(a.type(),a.value(),null)).equals(KeyMappingStore.canonical(new EncodedValue(b.type(),b.value(),null))))return false;
        }
        return true;
    }
    private static boolean usesParent(RowDecision decision,List<String> columns) {
        return switch(decision.action()){case INSERT_NEW,INSERT_PRESERVE->true;case UPDATE->!Collections.disjoint(decision.updateColumns(),columns);default->false;};
    }
    /**
     * Anahtar zincirindeki tek kaynak kolonunu kimliğiyle belirtir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Column(SourceRowId row,String name){}
    /**
     * Derin ilişki zincirini Java çağrı yığını kullanmadan adım adım çözer.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class Resolution {
        private final KeyMappingStore store;
        private final Map<Column,List<Column>> dependencies=new HashMap<>();
        private final Map<Column,EncodedValue> resolved=new HashMap<>();
        Resolution(KeyMappingStore store) {
            this.store=store;
            for(var edge:store.plan().dependencies().edges())if(usesParent(store.plan().rows().get(edge.child()),edge.childColumns())) {
                for(int i=0;i<edge.childColumns().size();i++)dependencies.computeIfAbsent(new Column(edge.child(),edge.childColumns().get(i)),ignored->new ArrayList<>()).add(new Column(edge.parent(),edge.parentColumns().get(i)));
            }
        }
        EncodedValue resolve(Column root) {
            var stack=new ArrayDeque<Frame>();var path=new HashSet<Column>();stack.push(new Frame(root));path.add(root);
            while(!stack.isEmpty()) {
                var frame=stack.peek();var column=frame.column;
                if(resolved.containsKey(column)){stack.pop();path.remove(column);continue;}
                var terminal=terminal(column);
                if(terminal!=null){resolved.put(column,terminal);continue;}
                var parents=dependencies.get(column);
                if(frame.position<parents.size()) {
                    var parent=parents.get(frame.position++);
                    if(!resolved.containsKey(parent)) {
                        if(!path.add(parent))throw new IllegalStateException("Bileşik anahtar döngüsünde bağımsız başlangıç değeri yok.");stack.push(new Frame(parent));
                    }
                    continue;
                }
                EncodedValue selected=null;
                for(var parent:parents) {
                    var value=resolved.get(parent);
                    if(value==null||value.value()==null)throw new IllegalStateException("Parent referans değeri henüz çözülmedi.");
                    if(selected!=null&&!KeyMappingStore.canonical(selected).equals(KeyMappingStore.canonical(value)))throw new IllegalStateException("Aynı kolon farklı parent değerlerine dönüşüyor.");selected=value;
                }
                try(var ignored=new OracleValueCodec().decode(selected,store.table(column.row()).columns().get(column.name()))){}
                catch(java.sql.SQLException error){throw new IllegalArgumentException("Dönüşmüş referans hedef tipe uymuyor.");}
                resolved.put(column,selected);
            }
            return resolved.get(root);
        }
        private EncodedValue terminal(Column column) {
            var mapped=store.find(column.row());if(mapped!=null)return required(mapped.referenceValues().get(column.name()));
            var decision=store.scope(column.row());var allocation=store.allocation(column.row()).orElseThrow(()->new IllegalStateException("Parent veya kayıt için bağımsız anahtar tahsisi eksik."));
            if(allocation.values().containsKey(column.name()))return allocation.values().get(column.name());
            if(allocation.pendingColumns().contains(column.name()))throw new IllegalStateException("Parent anahtarı gerçek INSERT sonucunu bekliyor.");
            if(decision.action()==DecisionAction.SKIP_REUSE||decision.action()==DecisionAction.UPDATE&&!decision.updateColumns().contains(column.name()))return required(store.plan().matches().get(column.row()).candidates().getFirst().preimage().get(column.name()));
            if(dependencies.containsKey(column))return null;
            return required(store.plan().keyRows().get(column.row()).values().get(column.name()));
        }
        private EncodedValue required(EncodedValue value){if(value==null||value.lob()!=null)throw new IllegalArgumentException("Anahtar projeksiyonu eksik veya skaler değil.");return value;}
    }
    /**
     * Bir kolonun sıradaki parent bağımlılığını izler.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class Frame {
        final Column column;
        int position;
        Frame(Column column){this.column=column;}
    }
}
