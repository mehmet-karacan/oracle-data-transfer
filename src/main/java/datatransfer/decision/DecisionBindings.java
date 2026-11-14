package datatransfer.decision;

import datatransfer.conflict.*;
import datatransfer.profile.*;
import java.io.IOException;
import java.util.*;

/**
 * Oracle Data Transfer kararlarının başka hedef veya değiştirilmiş önizlemeyle kullanılmasını engeller.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class DecisionBindings {
    /** Paket, profil, hedef ve satır ön görüntüsü bağlarını doğrular. Canlı veritabanı sorgulamaz. */
    public ValidationResult check(Preview preview,DecisionSet decisions)throws IOException {
        Objects.requireNonNull(preview);Objects.requireNonNull(decisions);var issues=new ArrayList<ValidationIssue>();
        if(!decisions.packageHash().equals(preview.packageHash()))issue(issues,"PACKAGE_CHANGED","Kararlar başka pakete ait.");
        if(!decisions.profileHash().equals(preview.profileHash()))issue(issues,"PROFILE_CHANGED","Kararlar başka profile ait.");
        if(!decisions.target().equals(preview.target().identity()))issue(issues,"TARGET_CHANGED","Kararlar başka hedef kimliğine ait.");
        if(!decisions.previewHash().equals(new PreviewHashes().preview(preview)))issue(issues,"PREVIEW_CHANGED","Kararların bağlandığı önizleme değişti.");
        return new ValidationResult(issues);
    }
    private void issue(List<ValidationIssue> issues,String code,String message){issues.add(new ValidationIssue(code,"$.decisions",message));}
}
