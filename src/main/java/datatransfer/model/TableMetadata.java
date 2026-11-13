package datatransfer.model;

import java.util.*;

/**
 * Oracle tablosunun erişim, kolon, anahtar ve yan etki bilgilerini tek görünümde sunar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record TableMetadata(TableId table, boolean temporary, Map<String,ColumnMetadata> columns,
    List<ConstraintMetadata> constraints, List<IndexMetadata> indexes, List<TriggerMetadata> triggers,
    boolean selectable, boolean policiesVisible, Set<String> enabledPolicies, Set<String> privileges) {
    public TableMetadata {
        columns = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(columns));
        constraints = List.copyOf(constraints); indexes = List.copyOf(indexes); triggers = List.copyOf(triggers);
        enabledPolicies = Set.copyOf(enabledPolicies); privileges = Set.copyOf(privileges);
    }
}
