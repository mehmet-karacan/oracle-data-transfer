package datatransfer.recovery;

import datatransfer.codec.EncodedValue;
import datatransfer.conflict.TargetRowId;
import datatransfer.decision.RowDecision;
import datatransfer.mapping.AllocationResult;
import datatransfer.mapping.KeyMapping;
import datatransfer.model.SourceRowId;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Oracle Data Transfer şifreli günlüğünde izin verilen olayları kapalı bir tür ailesi olarak tanımlar.
 * Ön ve son görüntüler LOB içeriği yerine doğrulanmış özet taşır. Otomatik geri dönüş betiği değildir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public sealed interface RunEvent {
    /**
     * İlk çerçevede planın kimlik bağlarını saklar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record Header(RunBinding binding) implements RunEvent {
        public Header {Objects.requireNonNull(binding);}
    }
    /**
     * Operatör kararlarını sınırlı gruplar halinde saklar. Dizi sırası karar özetiyle korunur.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record Decisions(List<RowDecision> rows) implements RunEvent {
        public Decisions {rows=List.copyOf(rows);if(rows.isEmpty()||rows.size()>1000)throw new IllegalArgumentException("Günlük karar grubu sınırı geçersiz.");}
        @Override public String toString(){return "Decisions[rowCount="+rows.size()+"]";}
    }
    /**
     * Yürütücünün bildirdiği işlem aşamasını saklar. Geçiş izni günlük yazıcısında denetlenir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record State(RunState state) implements RunEvent {public State {Objects.requireNonNull(state);}}
    /**
     * DML öncesinde ayrılmış anahtarları ve INSERT sonucunu bekleyen kolonları saklar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record Allocation(AllocationResult allocation) implements RunEvent {public Allocation {Objects.requireNonNull(allocation);}}
    /**
     * SQL yazımı öncesinde çözülen tam hedef anahtarını saklar. Yazım veya commit sonucu değildir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record FixedMapping(KeyMapping mapping) implements RunEvent {public FixedMapping {Objects.requireNonNull(mapping);}}
    /**
     * Kullanılacak mevcut hedef kaydın kilit altında doğrulanmış ön görüntüsünü saklar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record BeforeImage(SourceRowId source,TargetRowId target,Map<String,EncodedValue> values) implements RunEvent {
        public BeforeImage {Objects.requireNonNull(source);Objects.requireNonNull(target);values=Map.copyOf(values);if(values.isEmpty())throw new IllegalArgumentException("Ön görüntü boş olamaz.");}
        @Override public String toString(){return "BeforeImage[columnCount="+values.size()+"]";}
    }
    /**
     * Gerçek hedef anahtarını ve kontrol edilmiş son değerleri saklar. Bu olay commit kanıtı değildir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record RowResult(KeyMapping mapping,Map<String,EncodedValue> values) implements RunEvent {
        public RowResult {Objects.requireNonNull(mapping);values=Map.copyOf(values);if(values.isEmpty())throw new IllegalArgumentException("Son görüntü boş olamaz.");}
        @Override public String toString(){return "RowResult[state="+mapping.state()+", columnCount="+values.size()+"]";}
    }
}
