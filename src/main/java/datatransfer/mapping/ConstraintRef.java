package datatransfer.mapping;

import datatransfer.model.*;
import java.util.Objects;

/**
 * Oracle Data Transfer döngüsünde ertelenebilen mevcut FK constraint adını tablo kapsamıyla taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ConstraintRef(TableId table,String name) {
    public ConstraintRef {Objects.requireNonNull(table);if(!OracleIdentifier.valid(name))throw new IllegalArgumentException("Constraint adı geçersiz.");}
}
