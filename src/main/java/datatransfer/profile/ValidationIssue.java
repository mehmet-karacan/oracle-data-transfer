package datatransfer.profile;


/**
 * Hassas alan değerini yazmadan profil doğrulama hatasının kodunu ve alan yolunu taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ValidationIssue(String code, String path, String message) {}

