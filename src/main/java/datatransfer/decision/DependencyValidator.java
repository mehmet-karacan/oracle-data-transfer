package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.profile.*;
import java.util.*;

/**
 * Oracle Data Transfer kararlarının yazılacak FK değerleri için kullanılabilir parent bırakıp bırakmadığını denetler.
 * Atlanan kayıtları veya bağımsız seçilmiş çocukları kendiliğinden silmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class DependencyValidator {
    /** Eksik kararları ve yazılacak ilişkilerin çözülmemiş parent bağımlılıklarını raporlar. */
    public ValidationResult validate(DependencyGraph graph,Map<SourceRowId,RowDecision> decisions) {
        var issues=new ArrayList<ValidationIssue>();var positions=new HashMap<SourceRowId,Integer>();int position=0;
        for(var id:graph.rows()) {
            positions.put(id,position++);var decision=decisions.get(id);
            if(decision==null)issue(issues,"DECISION_REQUIRED",positions.get(id),"Her kaynak kayıt için açık karar gereklidir.");
            else if(!id.equals(decision.source()))issue(issues,"DECISION_SCOPE_MISMATCH",positions.get(id),"Karar başka kaynak kaydına ait.");
        }
        for(var id:decisions.keySet())if(!graph.rows().contains(id))issue(issues,"UNKNOWN_DECISION",null,"Karar paket dışında bir kayda ait.");
        for(var problem:graph.problems())if(needsParent(decisions.get(problem.child()),problem.childColumns()))
            issue(issues,problem.code(),positions.get(problem.child()),"Yazılacak ilişki için tek bir paket parent kaydı çözülemedi.");
        for(var edge:graph.edges())if(needsParent(decisions.get(edge.child()),edge.childColumns())) {
            var parent=decisions.get(edge.parent());
            if(parent==null||parent.action()==DecisionAction.SKIP_EXCLUDE)issue(issues,"EXCLUDED_PARENT",positions.get(edge.child()),"Yazılacak child ilişkisi için parent kararı eksik veya parent dışlanmış.");
        }
        return new ValidationResult(issues);
    }
    static boolean needsParent(RowDecision decision,List<String> columns) {
        if(decision==null)return false;
        return switch(decision.action()) {
            case INSERT_NEW,INSERT_PRESERVE->true;
            case UPDATE->!Collections.disjoint(decision.updateColumns(),columns);
            case SKIP_EXCLUDE,SKIP_REUSE->false;
        };
    }
    private void issue(List<ValidationIssue> issues,String code,Integer row,String message){issues.add(new ValidationIssue(code,row==null?"$.rows":"$.rows["+row+"]",message));}
}
