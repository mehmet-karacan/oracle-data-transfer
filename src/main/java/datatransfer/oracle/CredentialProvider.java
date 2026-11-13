package datatransfer.oracle;

/**
 * Parolayı bağlantı profilinden ayrı bir kimlik kaynağından temin eder.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public interface CredentialProvider {
    /** Çağıranın iş sonunda sıfırlayacağı yeni parola dizisini döndürür. */
    char[] resolve(String reference) throws java.io.IOException;
}
