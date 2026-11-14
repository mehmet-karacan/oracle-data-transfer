package datatransfer.decision;

import datatransfer.model.SourceRowId;
import datatransfer.conflict.TargetRowId;
import java.util.*;

/**
 * Oracle Data Transfer kaynak kaydının açık hedef seçimini ve kolon bazlı güncelleme izinlerini taşır.
 * Genel metin gösterimi kaynak ve hedef anahtar değerlerini içermez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record RowDecision(SourceRowId source,DecisionAction action,TargetRowId target,Set<String> updateColumns,Set<String> nullOverwriteColumns) {
    public RowDecision {
        Objects.requireNonNull(source);Objects.requireNonNull(action);
        updateColumns=updateColumns==null?Set.of():Set.copyOf(updateColumns);
        nullOverwriteColumns=nullOverwriteColumns==null?Set.of():Set.copyOf(nullOverwriteColumns);
    }
    @Override public String toString(){return "RowDecision[action="+action+", updateColumnCount="+updateColumns.size()+", nullOverwriteCount="+nullOverwriteColumns.size()+"]";}
}
