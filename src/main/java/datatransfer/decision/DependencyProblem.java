package datatransfer.decision;

import datatransfer.model.*;
import java.util.*;

/**
 * Oracle Data Transfer kaydının çözülemeyen parent bağımlılığını veri değerlerini rapora yazmadan tanımlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record DependencyProblem(SourceRowId child,List<String> childColumns,TableId parentTable,String code) {
    public DependencyProblem {Objects.requireNonNull(child);childColumns=List.copyOf(childColumns);Objects.requireNonNull(parentTable);Objects.requireNonNull(code);}
    @Override public String toString(){return "DependencyProblem[code="+code+", parentTable="+parentTable+", key=<redacted>]";}
}
