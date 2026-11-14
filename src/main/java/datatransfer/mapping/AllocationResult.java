package datatransfer.mapping;

import datatransfer.model.SourceRowId;
import datatransfer.codec.EncodedValue;
import java.util.*;

/**
 * Oracle Data Transfer kaydında bağımsız ayrılan değerleri ve INSERT sonucunu bekleyen kolonları taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record AllocationResult(SourceRowId source,Map<String,EncodedValue> values,Set<String> pendingColumns) {
    public AllocationResult {
        Objects.requireNonNull(source);values=Map.copyOf(values);pendingColumns=Set.copyOf(pendingColumns);
        if(!Collections.disjoint(values.keySet(),pendingColumns)||values.values().stream().anyMatch(v->v.lob()!=null||v.value()==null))throw new IllegalArgumentException("Anahtar tahsis sonucu geçersiz.");
    }
    @Override public String toString(){return "AllocationResult[valueCount="+values.size()+", pendingCount="+pendingColumns.size()+"]";}
}
