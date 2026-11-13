package datatransfer.model;

import java.util.List;

/**
 * İsimli ilişki yolunda takip edilecek tablo ve kolon eşlerini tanımlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record Relation(String name, TableId from, List<String> fromColumns, TableId to, List<String> toColumns, RelationDirection direction) {
    public Relation {
        fromColumns = fromColumns == null ? List.of() : List.copyOf(fromColumns);
        toColumns = toColumns == null ? List.of() : List.copyOf(toColumns);
    }
}

