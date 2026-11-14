package datatransfer.sqlclient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer sürüm sorgusunun yanıt vermeyen gerçek Windows sürecini sınırlı sürede kapattığını sınar.
 * Test yalnız kendi başlattığı alt süreci başarısızlık halinde temizler. Veritabanına bağlanmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class ClientExecutableTest {
    @Test @EnabledOnOs(OS.WINDOWS)
    void unresponsiveVersionProbeReturnsAndReapsOwnedProcess()throws Exception {
        var prior=ProcessHandle.current().descendants().map(ProcessHandle::pid).collect(java.util.stream.Collectors.toSet());
        var tasks=Executors.newVirtualThreadPerTaskExecutor();
        var result=tasks.submit(()->assertThrows(IOException.class,()->ClientExecutable.inspect(Path.of(System.getenv("SystemRoot"),"System32","cmd.exe"),ClientExecutable.Kind.SQLCL)));
        boolean timedOut=false;
        try {result.get(25,TimeUnit.SECONDS);}
        catch(TimeoutException failure){timedOut=true;}
        finally {
            // Yanlış seçilen istemci bu testin doğrudan çocuğudur. Başka bir kabuk sürecine dokunulmaz.
            var children=ProcessHandle.current().children().filter(p->!prior.contains(p.pid())&&p.info().command().map(c->c.toLowerCase(Locale.ROOT).endsWith("\\cmd.exe")).orElse(false)).toList();
            if(timedOut)children.forEach(ProcessHandle::destroyForcibly);
            tasks.shutdownNow();tasks.awaitTermination(10,TimeUnit.SECONDS);
            assertFalse(timedOut,"Sürüm zaman aşımı süreç sonlandırmasına ulaşmadı.");
            assertTrue(children.stream().noneMatch(ProcessHandle::isAlive),"Sürüm denetimi kendi çocuğunu açık bıraktı.");
        }
    }
}
