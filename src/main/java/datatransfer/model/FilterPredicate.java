package datatransfer.model;

import java.util.List;

/**
 * Bir başlangıç filtresinin kolonunu, işlemini ve bind değerlerini tanımlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record FilterPredicate(String column, FilterOperator operator, List<OracleValue> values) {
    public FilterPredicate { values = values == null ? List.of() : List.copyOf(values); }
}

