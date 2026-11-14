package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.decision.*;
import datatransfer.profile.ValidationIssue;
import java.util.*;

/**
 * Oracle Data Transfer yazma grafiğini kayıt düzeyinde sıralar ve gerçek döngü gruplarını ayırır.
 * Döngüde gerçek INSERT sonucunu bekleyen anahtarları ve ertelenemeyen FK'ları yazma başlamadan reddeder.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class DependencyOrder {
    /** Değişmez plandan sıralı gruplar üretir. SQL çalıştırmaz ve sequence tüketmez. */
    public OrderedOperations order(ExecutionPlan plan) {
        var rows=new ArrayList<SourceRowId>();var reused=new ArrayList<SourceRowId>();var excluded=new ArrayList<SourceRowId>();
        for(var entry:plan.rows().entrySet())switch(entry.getValue().action()){case SKIP_REUSE->reused.add(entry.getKey());case SKIP_EXCLUDE->excluded.add(entry.getKey());default->rows.add(entry.getKey());}
        int count=rows.size();var positions=new HashMap<SourceRowId,Integer>();for(int i=0;i<count;i++)positions.put(rows.get(i),i);
        var forward=graph(count);var reverse=graph(count);var active=new ArrayList<RowDependency>();
        for(var edge:plan.dependencies().edges()) {
            var child=plan.rows().get(edge.child());var parent=plan.rows().get(edge.parent());
            boolean writesFk=insert(child.action())||child.action()==DecisionAction.UPDATE&&!Collections.disjoint(child.updateColumns(),edge.childColumns());
            if(!writesFk||!insert(parent.action()))continue;
            int from=positions.get(edge.parent()),to=positions.get(edge.child());forward.get(from).add(to);reverse.get(to).add(from);active.add(edge);
        }
        var visited=new boolean[count];var finish=new ArrayList<Integer>();
        for(int i=0;i<count;i++)if(!visited[i]) {
            var stack=new ArrayDeque<Visit>();visited[i]=true;stack.push(new Visit(i));
            while(!stack.isEmpty()) {
                var visit=stack.peek();var children=forward.get(visit.row);
                if(visit.position<children.size()) {int next=children.get(visit.position++);if(!visited[next]){visited[next]=true;stack.push(new Visit(next));}}
                else {finish.add(visit.row);stack.pop();}
            }
        }
        int[] component=new int[count];Arrays.fill(component,-1);var members=new ArrayList<List<Integer>>();
        for(int i=finish.size()-1;i>=0;i--) {
            int root=finish.get(i);if(component[root]>=0)continue;int group=members.size();var values=new ArrayList<Integer>();var pending=new ArrayDeque<Integer>();component[root]=group;pending.push(root);
            while(!pending.isEmpty()){int row=pending.pop();values.add(row);for(int next:reverse.get(row))if(component[next]<0){component[next]=group;pending.push(next);}}
            values.sort(Integer::compareTo);members.add(values);
        }
        var definitions=new HashMap<TableId,TableProfile>();plan.profile().tables().forEach(t->definitions.put(t.table(),t));
        var internal=new ArrayList<List<RowDependency>>();var outgoing=new ArrayList<Set<Integer>>();int[] incoming=new int[members.size()];
        for(int i=0;i<members.size();i++){internal.add(new ArrayList<>());outgoing.add(new LinkedHashSet<>());}
        for(var edge:active) {
            int from=component[positions.get(edge.parent())],to=component[positions.get(edge.child())];
            if(from==to)internal.get(from).add(edge);else if(outgoing.get(from).add(to))incoming[to]++;
        }
        var groups=new ArrayList<OperationGroup>();var issues=new ArrayList<ValidationIssue>();
        for(int i=0;i<members.size();i++) {
            var sources=members.get(i).stream().map(rows::get).toList();boolean cyclic=sources.size()>1||!internal.get(i).isEmpty();var constraints=new HashSet<ConstraintRef>();
            if(cyclic) {
                for(var source:sources)if(plan.rows().get(source).action()==DecisionAction.INSERT_NEW&&definitions.get(source.table()).idStrategy().type()==IdStrategyType.IDENTITY_OR_TRIGGER)
                    issue(issues,"CYCLE_GENERATED_KEY","Kayıt döngüsünde INSERT sonucunu bekleyen anahtar var.");
                for(var edge:internal.get(i)) {
                    var child=plan.preview().target().tables().get(definitions.get(edge.child().table()).target());var parent=definitions.get(edge.parent().table()).target();
                    var generated=datatransfer.oracle.OracleGeneratedColumns.forInsert(definitions.get(edge.parent().table()),plan.preview().target().tables().get(parent));
                    if(!Collections.disjoint(generated,edge.parentColumns()))issue(issues,"CYCLE_GENERATED_KEY","Kayıt döngüsündeki parent referansı INSERT sonucunu bekliyor.");
                    for(var fk:child.constraints())if(fk.type().equals("R")&&fk.columns().equals(edge.childColumns())&&parent.equals(fk.referencedTable())&&fk.referencedColumns().equals(edge.parentColumns())) {
                        if(!fk.enabled()||!fk.validated()||!fk.deferrable())issue(issues,"CYCLE_NOT_DEFERRABLE","Kayıt döngüsü etkin, doğrulanmış ve ertelenebilir FK gerektirir.");
                        else constraints.add(new ConstraintRef(child.table(),fk.name()));
                    }
                }
            }
            groups.add(new OperationGroup(sources,cyclic,constraints));
        }
        if(!issues.isEmpty())throw new PlanValidationException(issues);
        var ready=new PriorityQueue<Integer>(Comparator.comparingInt(i->members.get(i).getFirst()));for(int i=0;i<incoming.length;i++)if(incoming[i]==0)ready.add(i);
        var ordered=new ArrayList<OperationGroup>();while(!ready.isEmpty()){int group=ready.remove();ordered.add(groups.get(group));for(int next:outgoing.get(group))if(--incoming[next]==0)ready.add(next);}
        if(ordered.size()!=groups.size())throw new IllegalStateException("Kayıt grupları sıralanamadı.");return new OrderedOperations(plan,ordered,reused,excluded);
    }
    private List<List<Integer>> graph(int count){var result=new ArrayList<List<Integer>>();for(int i=0;i<count;i++)result.add(new ArrayList<>());return result;}
    private boolean insert(DecisionAction action){return action==DecisionAction.INSERT_NEW||action==DecisionAction.INSERT_PRESERVE;}
    private void issue(List<ValidationIssue> issues,String code,String message){if(issues.stream().noneMatch(i->i.code().equals(code)))issues.add(new ValidationIssue(code,"$.rows",message));}
    /**
     * Grafiğin derinlik dolaşımını çağrı yığını yerine açık konumla yürütür.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class Visit {final int row;int position;Visit(int row){this.row=row;}}
}
