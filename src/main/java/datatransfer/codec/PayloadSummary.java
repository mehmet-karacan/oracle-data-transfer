package datatransfer.codec;

/**
 * Başarıyla kodlanan payload için satır, LOB ve toplam açılmış bayt sayısını verir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record PayloadSummary(long rowCount,long lobCount,long byteCount) {}
