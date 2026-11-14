package datatransfer.decision;

import datatransfer.model.*;
import java.util.*;

/**
 * Oracle Data Transfer child kaydının hangi kaynak parent ve kolon tuple'ına bağlı olduğunu taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record RowDependency(SourceRowId child,SourceRowId parent,List<String> childColumns,List<String> parentColumns,RelationKind kind,String relationName) {
    public RowDependency {
        Objects.requireNonNull(child);Objects.requireNonNull(parent);Objects.requireNonNull(kind);Objects.requireNonNull(relationName);
        childColumns=List.copyOf(childColumns);parentColumns=List.copyOf(parentColumns);
        if(childColumns.isEmpty()||childColumns.size()!=parentColumns.size())throw new IllegalArgumentException("Bağımlılık kolonları uyuşmuyor.");
    }
    @Override public String toString(){return "RowDependency[kind="+kind+", relation="+relationName+", keys=<redacted>]";}
}
