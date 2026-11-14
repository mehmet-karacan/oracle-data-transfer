package datatransfer.recovery;

import datatransfer.decision.RowDecision;
import datatransfer.mapping.*;
import datatransfer.model.SourceRowId;
import java.util.*;

/**
 * Oracle Data Transfer günlüğünün tamamından doğrulanmış karar, tahsis, eşleme ve görüntü özetlerini taşır.
 * READY_TO_COMMIT terminal kayıt yoksa belirsiz commit olur. Bu nesne yeniden uygulama veya yeni ID üretme yetkisi değildir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class RecoverableRun {
    private final RunBinding binding;
    private final RunState recordedState;
    private final Map<SourceRowId,RowDecision> decisions;
    private final Map<SourceRowId,AllocationResult> allocations;
    private final Map<SourceRowId,KeyMapping> mappings,fixedMappings;
    private final Map<SourceRowId,RecoveryImage> beforeImages,afterImages;
    private final long frameCount;
    private final String lastFrameHash;
    RecoverableRun(RunBinding binding,RunState recordedState,Map<SourceRowId,RowDecision> decisions,Map<SourceRowId,AllocationResult> allocations,
        Map<SourceRowId,KeyMapping> mappings,Map<SourceRowId,KeyMapping> fixedMappings,Map<SourceRowId,RecoveryImage> beforeImages,Map<SourceRowId,RecoveryImage> afterImages,long frameCount,String lastFrameHash) {
        this.binding=Objects.requireNonNull(binding);this.recordedState=Objects.requireNonNull(recordedState);
        this.decisions=immutable(decisions);this.allocations=immutable(allocations);this.mappings=immutable(mappings);this.fixedMappings=immutable(fixedMappings);
        this.beforeImages=immutable(beforeImages);this.afterImages=immutable(afterImages);this.frameCount=frameCount;this.lastFrameHash=lastFrameHash;
    }
    /** Günlüğün sabit paket, hedef ve plan bağlarını verir. */
    public RunBinding binding(){return binding;}
    /** Dosyada gerçekten bulunan son kalıcı aşamayı verir. */
    public RunState recordedState(){return recordedState;}
    /** Kesinti sonrası güvenli yorumu verir. APPLYING aşaması geri alınmış sayılmaz. */
    public RunState state(){return recordedState==RunState.READY_TO_COMMIT?RunState.COMMIT_UNKNOWN:recordedState;}
    /** Kaydedilmiş kararları değişmez sırayla verir. PREVIEWED aşamasında eksik olabilir. */
    public Map<SourceRowId,RowDecision> decisions(){return decisions;}
    /** Gerçek tahsisleri verir. Eksik kayıt için yeni değer üretmez. */
    public Map<SourceRowId,AllocationResult> allocations(){return allocations;}
    /** Yalnız kalıcı sonuç olayı bulunan gerçek hedef eşlemelerini verir. */
    public Map<SourceRowId,KeyMapping> mappings(){return mappings;}
    /** Yazım öncesinde sabitlenen hedefleri verir. Bunlar yazılmış veya commit edilmiş veri kanıtı değildir. */
    public Map<SourceRowId,KeyMapping> fixedMappings(){return fixedMappings;}
    /** Önceki hedef değerlerinin karşılaştırma özetlerini verir. */
    public Map<SourceRowId,RecoveryImage> beforeImages(){return beforeImages;}
    /** Yazımdan sonra kaydedilmiş hedef değerlerinin karşılaştırma özetlerini verir. */
    public Map<SourceRowId,RecoveryImage> afterImages(){return afterImages;}
    /** Tamamı doğrulanan çerçeve sayısını verir. */
    public long frameCount(){return frameCount;}
    /** Yüklenen son çerçevenin özetini verir. Tarihteki en uzun günlük olduğunun kanıtı değildir. */
    public String lastFrameHash(){return lastFrameHash;}
    private static <K,V> Map<K,V> immutable(Map<K,V> values){return Collections.unmodifiableMap(new LinkedHashMap<>(values));}
    @Override public String toString(){return "RecoverableRun[runId="+binding.runId()+", state="+state()+", resultCount="+mappings.size()+"]";}
}
