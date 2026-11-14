package datatransfer.sqlclient;

import java.io.IOException;

/**
 * Oracle Data Transfer yürütücüsünün tek SQL oturumuna komut ve tipli satır okuma sınırını tanımlar.
 * Kanal hatası ve commit kararı ayrıdır. Kapatma başarılı transaction sonucu olarak yorumlanmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
interface SqlClientConnection extends AutoCloseable {
    void exchange(String sql,String marker)throws IOException;
    void read(String sql,String marker,SqlRowImage image)throws IOException;
    @Override void close();
    /**
     * Yürütücü için yeni ve başka işlemlerle paylaşılmayan bir istemci oturumu açar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    @FunctionalInterface interface Factory {SqlClientConnection open(ClientExecutable client)throws IOException;}
}
