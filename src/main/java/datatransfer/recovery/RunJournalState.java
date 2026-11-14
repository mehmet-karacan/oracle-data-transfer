package datatransfer.recovery;

import datatransfer.codec.EncodedValue;
import datatransfer.conflict.TargetRowId;
import datatransfer.decision.*;
import datatransfer.mapping.AllocationResult;
import datatransfer.mapping.MappingState;
import datatransfer.mapping.KeyMapping;
import datatransfer.model.*;
import java.io.IOException;
import java.util.*;

/**
 * Oracle Data Transfer olaylarının sırasını ve karar kapsamını denetler. Kabulü kalıcı yazım sonrasına bırakır.
 * Son görüntüler veritabanından okunmuş gibi varsayılmaz. Bu doğrulama yürütücünün ayrı sorumluluğudur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class RunJournalState {
    private final RunBinding binding;
    private final Map<SourceRowId,RowDecision> decisions=new LinkedHashMap<>();
    private final Map<SourceRowId,AllocationResult> allocations=new HashMap<>();
    private final Map<SourceRowId,KeyMapping> fixed=new HashMap<>();
    private final Map<SourceRowId,RecoveryImage> before=new HashMap<>();
    private final Set<SourceRowId> completed=new HashSet<>();
    private final Map<TableId,UpdateGeneration> generation=new HashMap<>();
    private RunState state=RunState.PREVIEWED;
    private long activeCount;

    RunJournalState(RunBinding binding){this.binding=Objects.requireNonNull(binding);binding.updateGeneration().forEach(p->generation.put(p.source(),p));}
    RunState state(){return state;}

    /** Olayı doğrular ve yalnız başarılı kalıcı yazımdan sonra çağrılacak bellek güncellemesini döndürür. */
    Runnable check(RunEvent event)throws IOException {
        if(event instanceof RunEvent.Decisions group) {
            if(state!=RunState.PREVIEWED||decisions.size()+group.rows().size()>binding.rowCount())throw invalid();var ids=new HashSet<SourceRowId>();
            for(var row:group.rows()) {
                if(!ids.add(row.source())||decisions.containsKey(row.source()))throw invalid();
                boolean existing=row.action()==DecisionAction.UPDATE||row.action()==DecisionAction.SKIP_REUSE;
                if(existing!=(row.target()!=null)||row.action()==DecisionAction.UPDATE&&row.updateColumns().isEmpty()
                    ||row.action()!=DecisionAction.UPDATE&&(!row.updateColumns().isEmpty()||!row.nullOverwriteColumns().isEmpty())
                    ||!row.updateColumns().containsAll(row.nullOverwriteColumns()))throw invalid();
            }
            return ()->group.rows().forEach(row->decisions.put(row.source(),row));
        }
        if(event instanceof RunEvent.State change)return transition(change.state());
        if(state!=RunState.APPLYING)throw invalid();
        if(event instanceof RunEvent.Allocation allocation) {
            var source=allocation.allocation().source();active(source);if(allocations.containsKey(source)||completed.contains(source))throw invalid();
            return ()->allocations.put(source,allocation.allocation());
        }
        if(event instanceof RunEvent.BeforeImage image) {
            var row=active(image.source());if(row.target()==null||!row.target().equals(image.target())||before.containsKey(image.source())||completed.contains(image.source()))throw invalid();
            keyMatches(image.target(),image.values());var compact=RecoveryImage.from(image.target(),image.values());return ()->before.put(image.source(),compact);
        }
        if(event instanceof RunEvent.FixedMapping item) {
            var mapping=item.mapping();var row=active(mapping.source());var allocation=allocations.get(mapping.source());
            if(allocation==null||allocations.size()!=activeCount||!completed.isEmpty()||fixed.containsKey(mapping.source())
                ||mapping.state()!=MappingState.ALLOCATED||!binding.packageId().equals(mapping.packageId())||mapping.action()!=row.action()
                ||row.target()!=null&&!row.target().equals(mapping.target())||!Collections.disjoint(allocation.pendingColumns(),mapping.referenceValues().keySet()))throw invalid();
            keyMatches(mapping.target(),mapping.referenceValues());
            for(var entry:allocation.values().entrySet()) {
                var actual=mapping.referenceValues().get(entry.getKey());if(actual==null||!sameAllocated(entry.getValue(),actual))throw invalid();
            }
            return ()->fixed.put(mapping.source(),mapping);
        }
        if(event instanceof RunEvent.RowResult result) {
            var mapping=result.mapping();var row=active(mapping.source());var allocation=allocations.get(mapping.source());
            if(allocation==null||completed.contains(mapping.source())||!binding.packageId().equals(mapping.packageId())||mapping.action()!=row.action()
                ||mapping.state()!=(row.action()==DecisionAction.SKIP_REUSE?MappingState.REUSED:MappingState.WRITTEN)
                ||row.target()!=null&&!row.target().equals(mapping.target()))throw invalid();
            if(!fixed.isEmpty()) {
                var expected=fixed.get(mapping.source());
                if(fixed.size()!=activeCount||expected==null||!expected.target().table().equals(mapping.target().table())
                    ||!expected.target().key().columns().equals(mapping.target().key().columns())||!expected.referenceValues().keySet().equals(mapping.referenceValues().keySet()))throw invalid();
                for(var entry:expected.referenceValues().entrySet())if(!sameReference(entry.getValue(),mapping.referenceValues().get(entry.getKey())))throw invalid();
            }
            keyMatches(mapping.target(),result.values());
            if(!result.values().keySet().containsAll(allocation.pendingColumns()))throw invalid();
            for(var entry:mapping.referenceValues().entrySet())if(!Objects.equals(result.values().get(entry.getKey()),entry.getValue()))throw invalid();
            for(var entry:allocation.values().entrySet()) {
                var actual=result.values().get(entry.getKey());if(actual==null||!sameAllocated(entry.getValue(),actual))throw invalid();
            }
            if(row.target()!=null) {
                var image=before.get(mapping.source());if(image==null||!image.columns().keySet().equals(result.values().keySet()))throw invalid();
                Set<String> generated=Set.of();var policy=generation.get(mapping.source().table());
                if(row.action()==DecisionAction.UPDATE&&policy!=null) {
                    if(!policy.target().equals(mapping.target().table())||!image.columns().keySet().containsAll(policy.columns())
                        ||!Collections.disjoint(policy.columns(),mapping.referenceValues().keySet())||!Collections.disjoint(policy.columns(),row.updateColumns()))throw invalid();
                    generated=policy.columns();
                }
                var actual=RecoveryImage.from(mapping.target(),result.values());
                for(String name:image.columns().keySet())if(!row.updateColumns().contains(name)&&!generated.contains(name)&&!image.columns().get(name).equals(actual.columns().get(name)))throw invalid();
            }
            return ()->{completed.add(mapping.source());before.remove(mapping.source());};
        }
        throw invalid();
    }
    private Runnable transition(RunState next)throws IOException {
        boolean allowed=switch(state) {
            case PREVIEWED -> next==RunState.DECIDED||next==RunState.ROLLED_BACK;
            case DECIDED -> next==RunState.APPLYING||next==RunState.ROLLED_BACK;
            case APPLYING -> next==RunState.READY_TO_COMMIT||next==RunState.ROLLED_BACK;
            case READY_TO_COMMIT -> next==RunState.COMMITTED||next==RunState.ROLLED_BACK||next==RunState.COMMIT_UNKNOWN;
            default -> false;
        };
        if(!allowed)throw invalid();
        long count=activeCount;
        if(next==RunState.DECIDED) {
            if(decisions.size()!=binding.rowCount())throw invalid();
            var set=new DecisionSet(1,binding.decisionRevision(),binding.packageHash(),binding.profileHash(),binding.previewHash(),binding.target(),List.copyOf(decisions.values()));
            if(!new DecisionHashes().hash(set).equals(binding.decisionHash()))throw invalid();
            count=decisions.values().stream().filter(row->row.action()!=DecisionAction.SKIP_EXCLUDE).count();
        }
        if(next==RunState.READY_TO_COMMIT&&completed.size()!=activeCount)throw invalid();
        long acceptedCount=count;return ()->{activeCount=acceptedCount;state=next;};
    }
    private RowDecision active(SourceRowId source)throws IOException {
        var row=decisions.get(source);if(row==null||row.action()==DecisionAction.SKIP_EXCLUDE)throw invalid();return row;
    }
    private void keyMatches(TargetRowId target,Map<String,EncodedValue> values)throws IOException {
        for(int i=0;i<target.key().columns().size();i++) {
            var value=values.get(target.key().columns().get(i));if(value==null||value.value()==null||!new OracleValue(value.type(),value.value()).equals(target.key().values().get(i)))throw invalid();
        }
    }
    private boolean sameAllocated(EncodedValue expected,EncodedValue actual) {
        if(expected.type()!=actual.type()||actual.value()==null)return false;
        if(expected.type()==OracleType.CHAR||expected.type()==OracleType.NCHAR)return expected.value().replaceFirst(" +$", "").equals(actual.value().replaceFirst(" +$", ""));
        return new OracleValue(expected.type(),expected.value()).equals(new OracleValue(actual.type(),actual.value()));
    }
    private boolean sameReference(EncodedValue expected,EncodedValue actual) {
        if(expected.type()!=actual.type()||!Objects.equals(expected.zoneId(),actual.zoneId()))return false;
        if(expected.value()==null)return actual.value()==null;
        return sameAllocated(expected,actual);
    }
    private IOException invalid(){return new IOException("Günlük olayı karar kapsamına veya izinli işlem sırasına uymuyor.");}
}
