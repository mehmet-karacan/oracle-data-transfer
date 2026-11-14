package datatransfer.conflict;

import datatransfer.model.OracleIdentifier;
import java.util.*;

/**
 * Oracle Data Transfer hedef adayının hangi gerçek anahtar sorgusunda bulunduğunu açıklar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record MatchRule(Kind kind,String owner,String name,List<String> columns) {
    public MatchRule {
        Objects.requireNonNull(kind);
        if(!OracleIdentifier.valid(owner)||!OracleIdentifier.valid(name)||columns==null||columns.isEmpty()
            ||columns.stream().anyMatch(c->!OracleIdentifier.valid(c))||columns.stream().distinct().count()!=columns.size())
            throw new IllegalArgumentException("Eşleşme kuralı geçersiz.");
        columns=List.copyOf(columns);
    }
    /**
     * Anahtar çakışmasını profilde açıkça onaylanan iş kimliğinden ayırır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public enum Kind { PRIMARY_KEY,UNIQUE_CONSTRAINT,UNIQUE_INDEX,BUSINESS_KEY }
}
