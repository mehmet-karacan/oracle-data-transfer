package datatransfer.oracle;

import java.util.*;
import datatransfer.model.*;

/**
 * Profilin gerçek Oracle metadata bilgisine göre işlem engellerini sunar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record CapabilityReport(List<datatransfer.profile.ValidationIssue> issues) {
    public CapabilityReport { issues = List.copyOf(issues); }
    /** Çözümlenmemiş uyumluluk engeli bulunmadığında true döndürür. */
    public boolean supported() { return issues.isEmpty(); }
}
