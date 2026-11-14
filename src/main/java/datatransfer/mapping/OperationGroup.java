package datatransfer.mapping;

import datatransfer.model.SourceRowId;
import java.util.*;

/**
 * Oracle Data Transfer yazma sırasındaki tek kaydı veya birlikte hazırlanacak kayıt döngüsünü taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record OperationGroup(List<SourceRowId> rows,boolean cyclic,Set<ConstraintRef> deferredConstraints) {
    public OperationGroup {rows=List.copyOf(rows);deferredConstraints=Set.copyOf(deferredConstraints);if(rows.isEmpty()||!cyclic&&(!deferredConstraints.isEmpty()||rows.size()!=1))throw new IllegalArgumentException("İşlem grubu tutarsız.");}
    @Override public String toString(){return "OperationGroup[rowCount="+rows.size()+", cyclic="+cyclic+"]";}
}
