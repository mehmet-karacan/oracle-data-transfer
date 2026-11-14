package datatransfer.execution;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.codec.*;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.mapping.TargetRow;
import datatransfer.profile.ValidationIssue;
import java.io.IOException;
import java.sql.SQLException;
import java.util.*;

/**
 * Oracle Data Transfer yazımının bütün seçilmiş kolonlarını ve LOB özetlerini beklenen son görüntüyle karşılaştırır.
 * Transaction içinde okur. Commit, rollback veya iş verisi değişikliği yapmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class TargetVerifier {
    private final ExecutionPlan plan;
    private final CurrentTargetReader reader;
    private final OracleTextRules text;
    private final Map<TableId,TableProfile> definitions=new HashMap<>();
    /** Doğrulama oturumunu ve değişmez karar planını bağlar. */
    public TargetVerifier(OracleSession session,ExecutionPlan plan)throws SQLException,IOException {
        this.plan=Objects.requireNonNull(plan);reader=new CurrentTargetReader(session,plan);text=OracleTextRules.read(session.connection());plan.profile().tables().forEach(t->definitions.put(t.table(),t));
    }
    /** Beklenen gerçek anahtarla hedefi okur. Bir fark varsa işlemi durdurur, başarıda doğrulanmış hedef değerlerini verir. */
    public Map<String,EncodedValue> verify(TargetRow expected)throws SQLException,IOException {
        return verify(expected,Set.of());
    }
    /** Yalnız ilk UPDATE okumasında doğrulanmış audit üretimini alır. Sonraki kontroller gerçek değerle tam karşılaştırma yapar. */
    Map<String,EncodedValue> verifyUpdate(TargetRow expected,Set<String> generated)throws SQLException,IOException {
        if(expected.action()!=DecisionAction.UPDATE)throw new IllegalArgumentException("Audit üretim kontrolü UPDATE gerektirir.");
        return verify(expected,generated);
    }
    private Map<String,EncodedValue> verify(TargetRow expected,Set<String> generated)throws SQLException,IOException {
        var decision=plan.rows().get(expected.source());var definition=definitions.get(expected.source().table());
        if(decision==null||decision.action()==DecisionAction.SKIP_EXCLUDE||decision.action()!=expected.action()||!definition.target().equals(expected.table())
            ||expected.key()==null||!expected.pendingColumns().isEmpty()||!expected.key().columns().equals(definition.key().columns()))throw new IllegalArgumentException("Son görüntü plan veya anahtar kapsamıyla uyuşmuyor.");
        var included=new HashSet<String>();definition.columns().stream().filter(ColumnRule::included).forEach(c->included.add(c.name()));
        if(!included.equals(expected.values().keySet()))throw new IllegalArgumentException("Son görüntü bütün seçilmiş kolonları içermelidir.");
        var target=new TargetRowId(expected.table(),expected.key());var actual=reader.read(target,false,included).orElseThrow(this::mismatch);var result=new LinkedHashMap<String,EncodedValue>();
        var table=plan.preview().target().tables().get(expected.table());
        for(var entry:expected.values().entrySet()) {
            var value=entry.getValue();if(OracleKeyComparison.isText(value.type()))value=new EncodedValue(value.type(),text.pad(value.value(),table.columns().get(entry.getKey())),value.zoneId());
            var found=actual.get(entry.getKey());if(found==null||!generated.contains(entry.getKey())&&ColumnDiff.between(target,entry.getKey(),value,found).isPresent())throw mismatch();result.put(entry.getKey(),found);
        }
        return Collections.unmodifiableMap(result);
    }
    private PlanValidationException mismatch(){return new PlanValidationException(List.of(new ValidationIssue("TARGET_POSTIMAGE_MISMATCH","$.rows","Yazılan hedef kaydı beklenen kolon veya LOB değerleriyle uyuşmuyor.")));}
}
