package datatransfer.cli;

import java.io.IOException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer sır çözümlemesinde açık ortam eşlemesini, yeni parola dizisini ve hata gizliliğini sınar.
 * Ortam okuyucusu ve gizli konsol girişi test sınırında sağlanır. Gerçek kullanıcı parolası kullanılmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OperatorCredentialsTest {
    @Test void resolvesOnlyExplicitEnvironmentMappingAndReturnsIndependentArrays()throws Exception {
        var provider=new OperatorCredentials(Map.of("database","ODT_TEST_PASSWORD"),name->name.equals("ODT_TEST_PASSWORD")?"test-secret":null,ref->{throw new AssertionError("Unexpected console request");});
        char[] first=provider.resolve("database"),second=provider.resolve("database");
        assertArrayEquals("test-secret".toCharArray(),first);assertNotSame(first,second);
        Arrays.fill(first,'\0');assertArrayEquals("test-secret".toCharArray(),second);
        assertFalse(provider.toString().contains("test-secret"));
    }

    @Test void unmappedReferenceUsesHiddenPromptAndClearsPromptBuffer()throws Exception {
        char[] supplied="console-secret".toCharArray();
        var provider=new OperatorCredentials(Map.of(),name->{throw new AssertionError("Unexpected environment lookup");},ref->supplied);
        char[] result=provider.resolve("database");
        assertArrayEquals("console-secret".toCharArray(),result);assertArrayEquals(new char[supplied.length],supplied);
    }

    @Test void missingMappedEnvironmentDoesNotSilentlyFallBackToAnotherCredential() {
        var provider=new OperatorCredentials(Map.of("database","ODT_TEST_PASSWORD"),name->null,ref->{throw new AssertionError("Unexpected fallback");});
        assertThrows(IOException.class,()->provider.resolve("database"));
    }

    @Test void rejectsInvalidReferencesEmptyOrOversizedSecretsAndRedactsProviderFailures() {
        var provider=new OperatorCredentials(Map.of(),name->null,ref->{throw new IOException("private-value-from-console");});
        var error=assertThrows(IOException.class,()->provider.resolve("database"));
        assertFalse(error.toString().contains("private-value"));assertNull(error.getCause());
        assertThrows(IOException.class,()->provider.resolve("bad\nreference"));
        for(String value:List.of("","x".repeat(4097))) {
            var invalid=new OperatorCredentials(Map.of("database","ODT_TEST_PASSWORD"),name->value,ref->{throw new AssertionError("Unexpected fallback");});
            assertThrows(IOException.class,()->invalid.resolve("database"));
        }
    }
}
