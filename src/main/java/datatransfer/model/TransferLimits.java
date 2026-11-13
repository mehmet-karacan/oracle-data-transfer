package datatransfer.model;


/**
 * Profilin kayıt sayısı ve açılmış veri boyutu üst sınırlarını bayt cinsinden taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record TransferLimits(long maxRows, long maxUncompressedBytes, int maxRowBytes, int maxLobBytes, int chunkBytes) {
    /** İlk sürümün doğrulanacak kayıt ve boyut üst sınırlarını döndürür. */
    public static TransferLimits defaults() {
        return new TransferLimits(100_000, 1_073_741_824L, 1_048_576, 67_108_864, 4_194_304);
    }
}

