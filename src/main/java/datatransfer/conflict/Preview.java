package datatransfer.conflict;

import datatransfer.model.*;
import java.util.*;

/**
 * Oracle Data Transfer önizlemesini doğrulanmış paket, profil, hedef şema ve kayıt ön görüntülerine bağlar.
 * Kayıt ayrıntıları bellektedir. Genel metin gösterimi hassas değer içermez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class Preview {
    private final String packageHash,profileHash,metadataHash;
    private final MetadataSnapshot target;
    private final long targetScn;
    private final Map<SourceRowId,RowPreview> rows;
    private final Set<String> approvedTriggerHashes;
    Preview(String packageHash,String profileHash,String metadataHash,MetadataSnapshot target,long targetScn,Map<SourceRowId,RowPreview> rows,Set<String> approvedTriggerHashes) {
        this.packageHash=packageHash;this.profileHash=profileHash;this.metadataHash=metadataHash;this.target=target;this.targetScn=targetScn;
        this.rows=Collections.unmodifiableMap(new LinkedHashMap<>(rows));this.approvedTriggerHashes=Set.copyOf(approvedTriggerHashes);
    }
    /** Kararların bağlanacağı şifreli paket özetini verir. */
    public String packageHash(){return packageHash;}
    /** Önizlemede kullanılan profilin özetini verir. */
    public String profileHash(){return profileHash;}
    /** Hedef kimliği ve şemasının özetini verir. */
    public String metadataHash(){return metadataHash;}
    /** Canlı doğrulanan hedef metadata bilgisini verir. */
    public MetadataSnapshot target(){return target;}
    /** Bütün hedef kayıt sorgularının ortak SCN değerini verir. */
    public long targetScn(){return targetScn;}
    /** Yetkili karar akışı için kayıt önizlemelerini verir. Genel loga yazılmamalıdır. */
    public Map<SourceRowId,RowPreview> rows(){return rows;}
    /** Bu önizlemede açıkça onaylanmış trigger gövde özetlerini verir. */
    public Set<String> approvedTriggerHashes(){return approvedTriggerHashes;}
    @Override public String toString(){return "Preview[rowCount="+rows.size()+", targetScn="+targetScn+"]";}
}
