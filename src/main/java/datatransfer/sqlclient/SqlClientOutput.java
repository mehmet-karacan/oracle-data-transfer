package datatransfer.sqlclient;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * Oracle Data Transfer istemci çıktısını sınırlı satır tamponunda inceler ve yalnız güvenli durum bilgisini tutar.
 * Hazır işareti tam satır olmalıdır. İstemci veya Oracle hatası sonraki işaretlerle temizlenmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class SqlClientOutput {
    private static final Pattern ERROR=Pattern.compile("(?i)\\b(?:ORA|SP2|PLS)-[0-9]{4,5}\\b");
    private final StringBuilder line=new StringBuilder();
    private String expected,failure;private boolean started,matched,ended;private long count;private SqlRowImage image;
    synchronized void expect(String marker)throws IOException {
        expect(marker,null);
    }
    synchronized void expect(String marker,SqlRowImage image)throws IOException {
        requireHealthy();if(marker==null||!marker.matches("ODT_[A-Za-z0-9_]{1,160}"))throw new IllegalArgumentException("İstemci işareti geçersiz.");
        if(image!=null&&!marker.equals(image.marker()))throw new IllegalArgumentException("Satır görüntüsü başka işarete ait.");
        expected=marker;matched=false;this.image=image;count=0;
    }
    synchronized void accept(char value) {
        if(failure!=null)return;
        if(++count>64L*1024*1024){fail("OUTPUT_LIMIT");return;}
        if(value=='\n') {
            String text=line.toString();line.setLength(0);
            var error=ERROR.matcher(text);
            if(error.find()){fail(error.group().toUpperCase(java.util.Locale.ROOT));return;}
            text=text.strip().replaceFirst("^(?:SQL>\\s*)+","").strip();
            if(text.matches("(?i)^(?:unknown command|error starting at line|error report|not connected).*")){fail("CLIENT_ERROR");return;}
            try {
                if(image!=null&&image.frame(text))image.accept(text);
                if(expected!=null&&text.equals(expected)){if(image!=null)image.finish();matched=true;notifyAll();}
            }catch(IOException failure){fail("VALUE_PROTOCOL");}
        } else if(value!='\r') {
            if(line.length()>=32768){line.setLength(0);fail("LINE_LIMIT");return;}
            line.append(value);
            int n=line.length();
            if(n>=4&&line.substring(n-4).equals("SQL>")){started=true;notifyAll();}
        }
    }
    synchronized void end(){ended=true;notifyAll();}
    synchronized void fail(String code){if(failure==null)failure=code;line.setLength(0);matched=false;notifyAll();}
    synchronized boolean started(){return failure==null&&started;}
    synchronized boolean matched(){return failure==null&&matched;}
    synchronized void requireHealthy()throws IOException {if(failure!=null)throw new IOException("SQL istemcisi başarısız: "+failure);}
    synchronized void await(boolean startup,long deadline)throws IOException,InterruptedException {
        while(true) {
            requireHealthy();if(startup?started:matched)return;
            if(ended)throw new IOException("SQL istemcisi işaret doğrulanmadan kapandı.");
            long remaining=deadline-System.nanoTime();if(remaining<=0)throw new IOException("SQL istemcisi yanıt süresi aşıldı.");
            java.util.concurrent.TimeUnit.NANOSECONDS.timedWait(this,remaining);
        }
    }
    @Override public synchronized String toString(){return "SqlClientOutput[started="+started+", matched="+matched()+", failed="+(failure!=null)+"]";}
}
