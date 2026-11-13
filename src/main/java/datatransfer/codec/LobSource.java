package datatransfer.codec;

import java.io.*;

/**
 * Doğrulanmış paketin LOB içeriğini kodlayıcıya akış olarak sağlar.
 * Kodlayıcı ayrıca boyut ve özet doğrulaması yapar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@FunctionalInterface
public interface LobSource {
    /** Belirtilen içeriği açar. Akışı çağıran kod kapatır. */
    InputStream open(LobReference reference) throws IOException;
}
