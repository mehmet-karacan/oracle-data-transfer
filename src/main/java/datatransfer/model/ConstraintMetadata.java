package datatransfer.model;

import java.util.*;

/**
 * Oracle constraint kolon sırasını ve varsa referans verilen anahtarın kolonlarını korur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ConstraintMetadata(String owner, String name, String type, List<String> columns, boolean enabled,
    boolean validated, boolean deferrable, boolean initiallyDeferred, TableId referencedTable, List<String> referencedColumns, String deleteRule) {
    public ConstraintMetadata { columns = List.copyOf(columns); referencedColumns = List.copyOf(referencedColumns); }
}
