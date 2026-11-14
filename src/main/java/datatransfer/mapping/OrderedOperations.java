package datatransfer.mapping;

import datatransfer.model.SourceRowId;
import datatransfer.decision.ExecutionPlan;
import java.util.*;

/**
 * Oracle Data Transfer karar planının parent önce yazılacak gruplarını ve yazılmayan kayıtlarını ayırır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OrderedOperations {
    private final ExecutionPlan plan;
    private final List<OperationGroup> groups;
    private final List<SourceRowId> reused,excluded;
    private final Set<ConstraintRef> deferred;
    OrderedOperations(ExecutionPlan plan,List<OperationGroup> groups,List<SourceRowId> reused,List<SourceRowId> excluded) {
        this.plan=plan;this.groups=List.copyOf(groups);this.reused=List.copyOf(reused);this.excluded=List.copyOf(excluded);
        var references=new HashSet<ConstraintRef>();groups.forEach(g->references.addAll(g.deferredConstraints()));deferred=Set.copyOf(references);
    }
    /** Parent grupları child gruplarından önce verir. */ public List<OperationGroup> groups(){return groups;}
    /** Mevcut hedefi yazmadan kullanan kayıtları verir. */ public List<SourceRowId> reused(){return reused;}
    /** Operatörün açıkça dışladığı kayıtları verir. */ public List<SourceRowId> excluded(){return excluded;}
    /** Yalnız desteklenen kayıt döngülerinde gereken mevcut FK'ları verir. */ public Set<ConstraintRef> deferredConstraints(){return deferred;}
    /** Sıralamanın bağlı olduğu karar planını belirtir. */ public String planHash(){return plan.hash();}
    ExecutionPlan plan(){return plan;}
}
