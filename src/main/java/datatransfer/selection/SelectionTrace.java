package datatransfer.selection;

import java.util.List;

/**
 * İzin verilen başlangıç ve ilişki yolunun ulaştığı tekil kayıt sayısını içerik göstermeden kaydeder.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record SelectionTrace(int rootIndex,List<String> path,long rowCount) {
    public SelectionTrace { path=List.copyOf(path); }
}
