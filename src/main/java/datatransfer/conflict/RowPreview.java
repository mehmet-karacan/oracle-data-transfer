package datatransfer.conflict;

import java.util.*;

/**
 * Oracle Data Transfer kaydının eşleşme sonucunu ve her hedef adayının kolon farklarını toplar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record RowPreview(MatchResolution match,List<ColumnDiff> differences) {
    public RowPreview {Objects.requireNonNull(match);differences=List.copyOf(differences);}
    @Override public String toString(){return "RowPreview[match="+match+", differenceCount="+differences.size()+"]";}
}
