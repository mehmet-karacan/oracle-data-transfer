package datatransfer.cli;

import java.io.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer komut ayrıştırıcısının hatalı girdiyi çalıştırmadan ve sırları yazdırmadan reddetmesini sınar.
 * Veritabanı veya gerçek kullanıcı ortamı kullanılmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class MainTest {
    @Test void helpWorksWithoutConfigurationOrSecrets() {
        var output=new StringWriter();var error=new StringWriter();
        int result=Main.execute(new String[]{"--help"},new PrintWriter(output),new PrintWriter(error),name->{throw new AssertionError();},ref->{throw new AssertionError();});
        assertEquals(0,result);assertTrue(output.toString().contains("inspect"));assertTrue(output.toString().contains("export"));assertTrue(output.toString().contains("verify"));assertTrue(error.toString().isEmpty());
    }
    @Test void malformedArgumentsNeverReachConfigurationOrEchoValues() {
        for(var arguments:List.of(new String[]{},new String[]{"private-secret-command"},
                new String[]{"inspect","--password","private-secret-value"},
                new String[]{"verify","--config","private-secret-path","--config","again"},
                new String[]{"export","--config"},new String[]{"apply"})) {
            var output=new StringWriter();var error=new StringWriter();
            int result=Main.execute(arguments,new PrintWriter(output),new PrintWriter(error),name->{throw new AssertionError();},ref->{throw new AssertionError();});
            assertEquals(2,result);assertTrue(output.toString().isEmpty());assertFalse(error.toString().contains("private-secret"));assertFalse(error.toString().isEmpty());
        }
    }
}
