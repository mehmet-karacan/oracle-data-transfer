package datatransfer.sqlclient;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * Oracle Data Transfer canlı istemci testinde ilk kanal hatasının aşamasını ve izinli hata kodunu tutar.
 * SQL, satır değeri, parola, ham istemci çıktısı veya ham istisna mesajını saklamaz.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
final class SqlClientTrace {
    private static final Pattern DATABASE=Pattern.compile("\\b(?:ORA|SP2|PLS)-[0-9]{4,5}\\b");
    private int step;private String firstFailure;
    SqlClientConnection.Factory factory(SqlClientConnection.Factory actual) {
        return client->{
            try{return new TracedConnection(actual.open(client));}
            catch(IOException failure){record("OPEN",failure);throw failure;}
        };
    }
    String summary(){return " steps="+step+" firstFailure="+(firstFailure==null?"NONE":firstFailure);}
    private void record(String phase,IOException failure) {
        if(firstFailure!=null)return;String message=failure.getMessage(),category="IO_FAILURE";
        if(message!=null) {
            var matcher=DATABASE.matcher(message);
            if(matcher.find())category=matcher.group();
            else if(message.equals("SQL istemcisi yanıt süresi aşıldı."))category="RESPONSE_TIMEOUT";
            else if(message.equals("SQL istemcisi işaret doğrulanmadan kapandı."))category="EOF_BEFORE_MARKER";
            else if(message.equals("SQL istemcisine komut iletilemedi."))category="INPUT_IO";
            else if(message.equals("SQL istemcisi başarısız: VALUE_PROTOCOL"))category="VALUE_PROTOCOL";
        }
        firstFailure=phase+":"+category;
    }
    /**
     * Gerçek kanalın bütün çağrı ve yan etkilerini korur. İlk hatanın işlem numarasını yalnız test için ekler.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    private final class TracedConnection implements SqlClientConnection {
        private final SqlClientConnection actual;
        private TracedConnection(SqlClientConnection actual){this.actual=actual;}
        @Override public void exchange(String sql,String marker)throws IOException {
            int current=++step;try{actual.exchange(sql,marker);}catch(IOException failure){record("EXCHANGE_"+current,failure);throw failure;}
        }
        @Override public void read(String sql,String marker,SqlRowImage image)throws IOException {
            int current=++step;try{actual.read(sql,marker,image);}catch(IOException failure){record("READ_"+current,failure);throw failure;}
        }
        @Override public void close(){actual.close();}
    }
}
