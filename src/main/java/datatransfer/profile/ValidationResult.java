package datatransfer.profile;

import java.util.List;

/**
 * Profil doğrulamasında bulunan sorunları ve geçerlilik sonucunu sunar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ValidationResult(List<ValidationIssue> issues) {
    public ValidationResult { issues = List.copyOf(issues); }
    /** Doğrulama sorunu bulunmadığında true döndürür. */
    public boolean valid() { return issues.isEmpty(); }
}

