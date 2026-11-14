package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.conflict.*;
import datatransfer.archive.VerifiedPackage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/**
 * Oracle Data Transfer doğrulanmış kararlarını değişmez bir plana bağlar ve eşleme aşamasına anahtar projeksiyonlarını verir.
 * Gerçek ID tahsisi, dönüşüm sonrası çakışma kontrolü ve transaction doğrulaması ayrıca yapılmalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ExecutionPlan {
    private final UUID packageId;private final Profile profile;private final Preview preview;private final DecisionSet decisions;
    private final String decisionHash,hash;private final DependencyGraph dependencies;
    private final Map<SourceRowId,RowDecision> rows;private final Map<SourceRowId,RowEnvelope> keyRows;
    private final Map<SourceRowId,MatchResolution> matches;private final Map<SourceRowId,Set<String>> changes;
    ExecutionPlan(UUID packageId,Profile profile,Preview preview,DecisionSet decisions,DependencyGraph dependencies,Map<SourceRowId,RowDecision> rows,
            Map<SourceRowId,RowEnvelope> keyRows,Map<SourceRowId,MatchResolution> matches,Map<SourceRowId,Set<String>> changes)throws IOException {
        this.packageId=packageId;this.profile=profile;this.preview=preview;this.decisions=decisions;this.dependencies=dependencies;
        this.rows=Collections.unmodifiableMap(new LinkedHashMap<>(rows));this.keyRows=Collections.unmodifiableMap(new LinkedHashMap<>(keyRows));this.matches=Map.copyOf(matches);
        var copy=new LinkedHashMap<SourceRowId,Set<String>>();changes.forEach((id,names)->copy.put(id,Set.copyOf(names)));this.changes=Collections.unmodifiableMap(copy);
        decisionHash=new DecisionHashes().hash(decisions);
        try{hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(("ODT-PLAN-1\n"+packageId+"\n"+decisions.previewHash()+"\n"+decisionHash).getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException error){throw new IllegalStateException(error);}
    }
    /** Güncel operatör seçimleri ve paketle plan bağının hâlâ aynı olduğunu doğrular. Canlı hedef kontrolünün yerine geçmez. */
    public void requireCurrent(Preview current,DecisionSet choices,VerifiedPackage source)throws IOException {
        source.verifyUnchanged();
        if(!new DecisionBindings().check(current,choices).valid()||!choices.previewHash().equals(decisions.previewHash())||!new DecisionHashes().hash(choices).equals(decisionHash)
            ||!source.sha256().equals(decisions.packageHash())||!source.manifest().packageId().equals(packageId)||!source.manifest().profile().equals(profile))
            throw new IllegalArgumentException("Planın paket, önizleme veya güncel karar bağı değişti.");
    }
    /** Planın değişmez kimlik özetini verir. */ public String hash(){return hash;}
    /** Anahtar eşleme kapsamındaki paket kimliğini verir. */ public UUID packageId(){return packageId;}
    /** Kullanılan profil sözleşmesini verir. */ public Profile profile(){return profile;}
    /** Kararların bağlandığı önizlemeyi verir. */ public Preview preview(){return preview;}
    /** Operatörün açık karar sürümünü verir. */ public DecisionSet decisions(){return decisions;}
    /** Kayıtların açık kararlarını verir. */ public Map<SourceRowId,RowDecision> rows(){return rows;}
    /** Dışlamalardan ve mevcut hedef tüketicilerinden sonra çözülen eşleşmeleri verir. */ public Map<SourceRowId,MatchResolution> matches(){return matches;}
    /** Tam payload yerine yalnız anahtar ve ilişki değerlerini verir. */ public Map<SourceRowId,RowEnvelope> keyRows(){return keyRows;}
    /** Kaynak kayıtları arasındaki bağımlılık grafiğini verir. */ public DependencyGraph dependencies(){return dependencies;}
    /** Gerçek tahsis sonucunda değişebilecek kolonları verir. Unique doğrulaması sayılmaz. */ public Map<SourceRowId,Set<String>> potentialChanges(){return changes;}
    @Override public String toString(){return "ExecutionPlan[hash="+hash+", rowCount="+rows.size()+"]";}
}
