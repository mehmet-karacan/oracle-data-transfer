package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.codec.EncodedValue;
import datatransfer.conflict.TargetRowId;
import datatransfer.decision.DecisionAction;
import java.util.*;

/**
 * Oracle Data Transfer kaydının hedef değerlerini, yazılacak kolonlarını ve henüz dönmemiş anahtarlarını taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record TargetRow(SourceRowId source,TableId table,DecisionAction action,Map<String,EncodedValue> values,Set<String> writeColumns,
    Set<String> pendingColumns,KeyTuple key,Map<String,EncodedValue> referenceValues) {
    public TargetRow {
        Objects.requireNonNull(source);Objects.requireNonNull(table);Objects.requireNonNull(action);values=Map.copyOf(values);
        writeColumns=Set.copyOf(writeColumns);pendingColumns=Set.copyOf(pendingColumns);referenceValues=Map.copyOf(referenceValues);
        if(!values.keySet().containsAll(writeColumns)||!Collections.disjoint(values.keySet(),pendingColumns)||pendingColumns.isEmpty()&&key==null)throw new IllegalArgumentException("Hedef kayıt kolonları tutarsız.");
    }
    /** Bütün üretilen değerler belli olduğunda paket kapsamına ait eşlemeyi oluşturur. */
    public KeyMapping mapping(UUID packageId,MappingState state) {
        if(!pendingColumns.isEmpty()||key==null)throw new IllegalStateException("Hedef anahtarı INSERT sonucunu bekliyor.");
        return new KeyMapping(packageId,source,new TargetRowId(table,key),action,state,referenceValues);
    }
    @Override public String toString(){return "TargetRow[action="+action+", writeCount="+writeColumns.size()+", pendingCount="+pendingColumns.size()+"]";}
}
