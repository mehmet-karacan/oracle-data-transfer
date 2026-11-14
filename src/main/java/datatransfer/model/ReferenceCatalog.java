package datatransfer.model;

import java.util.*;

/**
 * Oracle Data Transfer hedeflerine gelen FK ilişkilerini ve sözlük görünürlüğünün tam olup olmadığını taşır.
 * Kısmi keşif, unique anahtarın referans edilmediğini kanıtlamaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ReferenceCatalog(boolean complete,Map<TableId,List<ForeignKeyMetadata>> incoming) {
    public ReferenceCatalog {
        var copy=new LinkedHashMap<TableId,List<ForeignKeyMetadata>>();
        incoming.forEach((parent,relations)->{
            Objects.requireNonNull(parent);var entries=List.copyOf(relations);
            if(entries.stream().anyMatch(r->!parent.equals(r.parentTable())||r.childColumns().isEmpty()||r.childColumns().size()!=r.parentColumns().size()))
                throw new IllegalArgumentException("Gelen referans kataloğu tutarsız.");
            copy.put(parent,entries);
        });incoming=Collections.unmodifiableMap(copy);
    }
    /** Referans edilen unique tuple'ları verir. Katalog kısmi ise bütün unique constraint kolonlarını korur. */
    public Set<List<String>> protectedUniqueKeys(TableMetadata table) {
        var references=incoming.get(table.table());if(references==null)throw new IllegalArgumentException("Tablonun gelen referans keşfi eksik.");
        var keys=new HashSet<List<String>>();references.forEach(r->keys.add(r.parentColumns()));
        if(!complete)table.constraints().stream().filter(c->c.type().equals("U")).forEach(c->keys.add(c.columns()));
        return Set.copyOf(keys);
    }
}
