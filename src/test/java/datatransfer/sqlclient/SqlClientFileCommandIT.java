package datatransfer.sqlclient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer kabul yardımcısının gerçek @ dosya açmasını yol türlerine göre ayırır.
 * Dosyadaki anonim blok ayırt edilebilir hata verir. Tablo, iş DML'i veya commit çalıştırılmaz.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class SqlClientFileCommandIT {
    @TempDir Path directory;
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void executesTheFileAtAsciiSpacedAndTurkishPaths(ClientExecutable.Kind kind)throws Exception {
        for(String folder:new String[]{"plain","plain path","Türkçe path ğ"}) {
            Path parent=Files.createDirectory(directory.resolve(folder));Path file=parent.resolve("probe.sql");
            Files.writeString(file,"BEGIN\nRAISE_APPLICATION_ERROR(-20991,'ODT_FILE_OPENED');\nEND;\n/\n",StandardCharsets.UTF_8);
            var error=assertThrows(IOException.class,()->NativeSqlFileSession.runFileCommand(kind,file,directory,false));
            assertTrue(error.getMessage().contains("ORA-20991"),folder+": "+error.getMessage());
        }
    }
}
