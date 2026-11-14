package datatransfer.recovery;

import java.io.IOException;

/**
 * Oracle Data Transfer yürütücüsüne plan bağı ve kalıcı olay yazımı sözleşmesi sağlar.
 * Başarılı dönüş olayın günlükte kalıcı yazım isteğini tamamladığını belirtir. Veritabanı commit işlemi yapmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public interface RunJournal extends AutoCloseable {
    /** Günlüğün değişmez paket, plan ve hedef kapsamını verir. */
    RunBinding binding();
    /** Son başarılı kalıcı olaydan sonraki aşamayı verir. Bağlantı kopmasında gerçek hedef sonucu ayrıca araştırılır. */
    RunState state();
    /** Geçerli olayı kalıcı yazar. Hata sonrası aynı yazıcı üzerinden devam edilmemelidir. */
    void appendDurable(RunEvent event)throws IOException;
    /** Yerel kaynakları kapatır. Günlüğü silmez veya veritabanı işlemi yapmaz. */
    @Override void close()throws IOException;
}
