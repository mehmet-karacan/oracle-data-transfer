package datatransfer.sqlclient;

import org.junit.jupiter.api.Test;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer istemci çıktısında hata, hazır işareti ve sınırlı bellek davranışını sınar.
 * Ham Oracle çıktısı hata mesajına veya genel metin gösterimine taşınmamalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class SqlClientOutputTest {
    @Test void requiresExactMarkerInsteadOfEchoedSqlOrSubstring()throws Exception {
        var output=new SqlClientOutput();output.expect("ODT_test_READY_2");
        feed(output,"SQL> select 'ODT_test_READY_2' from dual;\r\nnot_ODT_test_READY_2\n");assertFalse(output.matched());
        feed(output,"SQL> ODT_test_READY_2\r\n");assertTrue(output.matched());
    }
    @Test void splitErrorPoisonsLaterSuccessAndDoesNotExposeRawText()throws Exception {
        for(String code:new String[]{"SP2-0734","ORA-00001","PLS-00103"}) {
            var output=new SqlClientOutput();output.expect("ODT_done");
            feed(output,code.substring(0,3));feed(output,code.substring(3)+": private payload\nODT_done\n");
            var failure=assertThrows(IOException.class,output::requireHealthy);
            assertTrue(failure.getMessage().contains(code));assertFalse(failure.getMessage().contains("private"));assertFalse(output.matched());
            assertThrows(IOException.class,()->output.expect("ODT_next"));
        }
    }
    @Test void startupPromptNeedsNoNewlineAndNewPhaseCannotReuseOldMarker()throws Exception {
        var output=new SqlClientOutput();feed(output,"SQLcl banner\r\nSQL> ");assertTrue(output.started());
        output.expect("ODT_one");feed(output,"ODT_one\n");assertTrue(output.matched());
        output.expect("ODT_two");assertFalse(output.matched());feed(output,"ODT_one\n");assertFalse(output.matched());
    }
    @Test void oversizedLineFailsClosedWithoutRetainingOrReportingThePayload()throws Exception {
        var output=new SqlClientOutput();feed(output,"x".repeat(32769));
        var error=assertThrows(IOException.class,output::requireHealthy);assertFalse(error.getMessage().contains("xxxx"));assertFalse(output.matched());
    }
    @Test void recognizesSqlclErrorAfterWhitespaceAndRepeatedPrompts()throws Exception {
        var output=new SqlClientOutput();output.expect("ODT_done");
        feed(output," SQL> SQL> Error starting at line : 1 in command -\nprivate_value\nODT_done\n");
        assertThrows(IOException.class,output::requireHealthy);assertFalse(output.matched());
    }
    private static void feed(SqlClientOutput output,String text){for(char value:text.toCharArray())output.accept(value);}
}
