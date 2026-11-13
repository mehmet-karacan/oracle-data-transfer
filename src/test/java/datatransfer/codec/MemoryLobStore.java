package datatransfer.codec;

import datatransfer.model.OracleType;
import java.io.*;
import java.util.*;

/**
 * Yalnız testlerin küçük yapay LOB değerlerini bellekte tutar. Ürün deposu değildir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class MemoryLobStore implements LobSink,LobSource {
    final Map<String,byte[]> data=new HashMap<>();
    int aborted;
    @Override public LobWrite begin(OracleType type) { return new Write(); }
    @Override public InputStream open(LobReference reference) throws IOException {
        var bytes=data.get(reference.id());if(bytes==null)throw new IOException("Test LOB bulunamadı.");return new ByteArrayInputStream(bytes);
    }
    /**
     * Tamamlanan test yazımını belleğe ekler, yarım yazımı sayar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private final class Write implements LobWrite {
        private final ByteArrayOutputStream output=new ByteArrayOutputStream();
        private boolean finished;
        public OutputStream output() { return output; }
        public String finish() { String id=UUID.randomUUID().toString();data.put(id,output.toByteArray());finished=true;return id; }
        public void close() { if(!finished)aborted++; }
    }
}
