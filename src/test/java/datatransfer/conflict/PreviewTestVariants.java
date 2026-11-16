package datatransfer.conflict;

import datatransfer.model.*;
import java.io.IOException;

/**
 * Oracle Data Transfer kabul testlerinde gerçek önizlemenin yalnız hedef kimliğini değiştirir.
 * Hash bağlarını yeniden kurarak testin bozuk imza yerine canlı hedef denetimini sınamasını sağlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class PreviewTestVariants {
    /** Kayıt ve şema içeriğini korur. Yeni kimliğin gerçek bir veritabanına ait olduğunu iddia etmez. */
    public static Preview withIdentity(Preview original,TargetIdentity identity)throws IOException {
        var before=original.target();var metadata=new MetadataSnapshot(identity,before.side(),before.tables(),before.sequences(),before.issues(),before.inspectedAt());
        return new Preview(original.packageHash(),original.profileHash(),new PreviewHashes().metadata(metadata),metadata,
            original.targetScn(),original.rows(),original.approvedTriggerHashes(),original.references());
    }
    private PreviewTestVariants(){}
}
