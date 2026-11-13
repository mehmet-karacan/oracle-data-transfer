package datatransfer.model;

import java.util.*;

/**
 * Hedef çakışma kontrolünü etkileyen indeksin benzersizlik ve ifade özelliklerini tutar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record IndexMetadata(String owner, String name, boolean unique, String type, String status, List<String> columns, boolean expressionBased) {
    public IndexMetadata { columns = List.copyOf(columns); }
}
