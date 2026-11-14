package datatransfer.archive;

import java.util.UUID;

/**
 * Şifreli parçanın paketini, sırasını ve içerik türünü korunan başlığa bağlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record CryptoContext(UUID packageId,int sequence,String kind) {
    public CryptoContext {
        if(packageId==null||kind==null||!java.util.Set.of("ROWS","LOB","MANIFEST").contains(kind)
            ||("MANIFEST".equals(kind)?sequence!=-1:sequence<0||sequence>=8191))throw new IllegalArgumentException("Şifreli parça bağlamı geçersiz.");
    }
}
