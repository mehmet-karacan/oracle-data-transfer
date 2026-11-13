package datatransfer.model;

import java.util.List;

/**
 * Başlangıç tablosunu, birlikte uygulanacak filtreleri ve izinli ilişki yollarını tutar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record RootSelection(TableId table, List<FilterPredicate> filters, List<List<String>> relationPaths) {
    public RootSelection {
        filters = filters == null ? List.of() : List.copyOf(filters);
        relationPaths = relationPaths == null ? List.of() : relationPaths.stream().map(List::copyOf).toList();
    }
}

