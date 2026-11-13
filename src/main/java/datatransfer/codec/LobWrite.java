package datatransfer.codec;

import java.io.*;

/**
 * Tek LOB yazımının akışını ve yayınlama sınırını yönetir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public interface LobWrite extends AutoCloseable {
    /** Yazılacak akışı döndürür. Akış finish çağrısından önce kapatılır. */
    OutputStream output() throws IOException;
    /** Tam yazımı mühürler ve içerik kimliğini döndürür. */
    String finish() throws IOException;
    /** Finish yapılmadıysa kısmi yazımı iptal eder ve kaynakları serbest bırakır. */
    @Override void close() throws IOException;
}
