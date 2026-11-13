package datatransfer.codec;

import datatransfer.model.RowEnvelope;
import java.io.IOException;

/**
 * Son maskelemesi uygulanmış kayıtları paketleyiciye teslim eder.
 * Bütün payload başarıyla bitmeden kısmi çıktı yayımlanmamalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@FunctionalInterface
public interface RowSink {
    /** Aynı kaydın doğrulanmış modelini ve NDJSON baytlarını tüketir. */
    void accept(RowEnvelope row,byte[] ndjson)throws IOException;
}
