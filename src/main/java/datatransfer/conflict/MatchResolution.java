package datatransfer.conflict;

import datatransfer.model.SourceRowId;
import java.util.*;

/**
 * Oracle Data Transfer kaynak kaydının hedef adaylarını ve karar verilmeden önceki eşleşme durumunu taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record MatchResolution(SourceRowId source,Status status,Reason reason,List<MatchCandidate> candidates) {
    public MatchResolution {
        Objects.requireNonNull(source);Objects.requireNonNull(status);Objects.requireNonNull(reason);candidates=List.copyOf(candidates);
    }
    @Override public String toString(){return "MatchResolution[status="+status+", reason="+reason+", candidateCount="+candidates.size()+"]";}
    /**
     * Eşleşmeyen kaydı, doğrulanmamış çakışmayı, iş eşleşmesini ve belirsizliği ayırır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public enum Status { NONE,UNVERIFIED,VERIFIED,AMBIGUOUS }
    /**
     * Operatöre gösterilecek eşleşme veya engel nedenini değerlerden bağımsız tanımlar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public enum Reason { NO_MATCH,NO_BUSINESS_MATCH,BUSINESS_MATCH,DIFFERENT_TARGETS,SHARED_TARGET }
}
