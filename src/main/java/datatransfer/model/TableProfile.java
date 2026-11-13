package datatransfer.model;

import java.util.List;

/**
 * Bir tablonun hedef eşlemesini, anahtarını ve kolon kurallarını bir arada tutar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record TableProfile(TableId table, TableId target, StableKey key, List<ColumnRule> columns, List<String> matchColumns, IdStrategy idStrategy) {
    public TableProfile {
        columns = columns == null ? List.of() : List.copyOf(columns);
        matchColumns = matchColumns == null ? List.of() : List.copyOf(matchColumns);
    }
}

