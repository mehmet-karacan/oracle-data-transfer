package datatransfer.recovery;

import datatransfer.model.SourceRowId;
import java.util.*;

/**
 * Oracle Data Transfer kurtarmasında hedefin tek SCN üzerindeki gözlemini ve eksik kanıtları raporlar.
 * Gözlenen ön veya son durum geçmiş commit kanıtı değildir. Yeniden uygulama ya da geri dönüş yetkisi vermez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ReconciliationReport(UUID runId,RunState runState,Observation observation,long scn,Map<SourceRowId,RowObservation> rows,String reason) {
    public ReconciliationReport {Objects.requireNonNull(runId);Objects.requireNonNull(runState);Objects.requireNonNull(observation);rows=Collections.unmodifiableMap(new LinkedHashMap<>(rows));Objects.requireNonNull(reason);}
    /**
     * Bütün kayıtların birlikte gösterdiği mevcut hedef durumunu sınıflandırır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public enum Observation { OBSERVED_BEFORE, OBSERVED_AFTER, AMBIGUOUS }
    /**
     * Bir kaydın önceki ve sonraki görüntüyle eşleşmesini değerleri açığa çıkarmadan taşır.
     * İki eşleşmenin birlikte doğru olması kayıt üzerinden commit sonucu ayırt edilemediğini gösterir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public record RowObservation(boolean matchesBefore,boolean matchesAfter,String reason) {public RowObservation {Objects.requireNonNull(reason);}}
    @Override public String toString(){return "ReconciliationReport[runId="+runId+", state="+runState+", observation="+observation+", rowCount="+rows.size()+", reason="+reason+"]";}
}
