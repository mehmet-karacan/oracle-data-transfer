package datatransfer.model;

import java.util.*;

/**
 * Oracle tablosunun erişim, kolon, anahtar ve yan etki bilgilerini tek görünümde sunar.
 * CHECK kurallarının tam metin ve durum özetini de önizleme onayına taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record TableMetadata(TableId table, boolean temporary, Map<String,ColumnMetadata> columns,
    List<ConstraintMetadata> constraints, List<IndexMetadata> indexes, List<TriggerMetadata> triggers,
    boolean selectable, boolean policiesVisible, Set<String> enabledPolicies, Set<String> privileges, String checkConstraintsHash) {
    public TableMetadata {
        columns = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(columns));
        constraints = List.copyOf(constraints); indexes = List.copyOf(indexes); triggers = List.copyOf(triggers);
        enabledPolicies = Set.copyOf(enabledPolicies); privileges = Set.copyOf(privileges);
        if(checkConstraintsHash!=null&&!checkConstraintsHash.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("CHECK metadata özeti geçersiz.");
    }
    /** CHECK kanıtı bulunmayan bellek modelleri için eski kurucuyu korur. Canlı okuyucu her zaman dolu özet üretir. */
    public TableMetadata(TableId table,boolean temporary,Map<String,ColumnMetadata> columns,List<ConstraintMetadata> constraints,
        List<IndexMetadata> indexes,List<TriggerMetadata> triggers,boolean selectable,boolean policiesVisible,Set<String> enabledPolicies,Set<String> privileges) {
        this(table,temporary,columns,constraints,indexes,triggers,selectable,policiesVisible,enabledPolicies,privileges,null);
    }
}
