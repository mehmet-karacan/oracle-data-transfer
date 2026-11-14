package datatransfer.decision;

import datatransfer.profile.ValidationIssue;
import java.util.*;

/**
 * Oracle Data Transfer planının neden oluşturulamadığını veri değerlerini hata metnine taşımadan bildirir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class PlanValidationException extends IllegalArgumentException {
    private final List<ValidationIssue> issues;
    public PlanValidationException(List<ValidationIssue> issues){super("Aktarım karar planı doğrulanamadı.");this.issues=List.copyOf(issues);}
    /** Operatörün düzeltmesi gereken alanları ve güvenli hata kodlarını verir. */
    public List<ValidationIssue> issues(){return issues;}
}
