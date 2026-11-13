package datatransfer.model;

import java.util.List;

/**
 * Seçilen tabloda kayıt tekilleştirmesi için beyan edilen anahtar kolonlarını tutar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record StableKey(KeyKind kind, List<String> columns) {
    public StableKey { columns = columns == null ? List.of() : List.copyOf(columns); }
}

