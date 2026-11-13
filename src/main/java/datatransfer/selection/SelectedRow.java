package datatransfer.selection;

import datatransfer.model.*;
import java.util.Map;

/**
 * Seçilen kaydın anahtarını ve yalnız ilişki dolaşımı için gereken skaler değerlerini tutar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record SelectedRow(SourceRowId id,Map<String,OracleValue> traversalValues) {
    public SelectedRow { traversalValues=Map.copyOf(traversalValues); }
}
