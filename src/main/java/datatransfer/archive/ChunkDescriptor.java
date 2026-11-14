package datatransfer.archive;

/**
 * Oracle Data Transfer parçasının sırasını, içerik grubunu ve şifreli bayt özetini manifeste kaydeder.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ChunkDescriptor(int sequence,String kind,String contentId,int part,int plainBytes,String sha256) {
    /** Kapsayıcı içindeki sabit parça yolunu üretir. Disk yolu değildir. */
    public String entryName(){return "chunks/"+String.format(java.util.Locale.ROOT,"%08d",sequence)+".jwe";}
}
