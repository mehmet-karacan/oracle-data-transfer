package datatransfer.sqlclient;

import datatransfer.archive.VerifiedPackage;
import datatransfer.codec.OracleTextRules;
import datatransfer.decision.*;
import datatransfer.mapping.*;
import java.io.IOException;
import java.util.Objects;

/**
 * Oracle Data Transfer onaylı planını ve ayrılmış ID'lerini SQL istemcisi için sabit bir çıktıya dönüştürür.
 * Bütün aktif kayıtların betik sınırlarını önceden denetler. Veritabanına yazmaz ve commit üretmez.
 * Canlı hedef doğrulaması, kilit ve günlükle uygulama yürütücünün sorumluluğudur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class SqlScriptRenderer {
    private final OracleTextRules text;
    /** Hedef bağlantısından doğrulanmış karakter kümesi kurallarını alır. */
    public SqlScriptRenderer(OracleTextRules text){this.text=Objects.requireNonNull(text);}
    /** Açık payload dosyası oluşturmadan bütün kayıtları dolaşır ve değişmez ID kopyasıyla çıktı sözleşmesi verir. */
    public ScriptArtifact render(ExecutionPlan plan,KeyMappingStore fixedMappings,VerifiedPackage source)throws IOException {
        Objects.requireNonNull(plan);Objects.requireNonNull(fixedMappings);Objects.requireNonNull(source);
        plan.requireCurrent(plan.preview(),plan.decisions(),source);fixedMappings.requirePlan(plan);
        var capabilities=new SqlClientCapabilities().check(plan,plan.preview().target());if(!capabilities.supported())throw new PlanValidationException(capabilities.issues());
        var copy=fixedMappings.readOnlySnapshot();
        for(var entry:plan.rows().entrySet())if(entry.getValue().action()!=DecisionAction.SKIP_EXCLUDE) {
            copy.allocation(entry.getKey()).orElseThrow(()->new IllegalStateException("SQL çıktısı için bütün anahtar tahsisleri gereklidir."));
            if(copy.mapping(entry.getKey()).map(m->m.state()==MappingState.WRITTEN).orElse(false))throw new IllegalStateException("Daha önce yazılmış eşleme SQL çıktısında yeniden kullanılamaz.");
        }
        var artifact=new ScriptArtifact(plan,copy,source,text);long[] seen={0};
        try {
            source.forEachRow(row->{var decision=plan.rows().get(row.id());if(decision!=null&&decision.action()!=DecisionAction.SKIP_EXCLUDE){artifact.operation(row);seen[0]++;}});
        }catch(java.sql.SQLException failure){throw new IOException("SQL çıktısı paket denetimi tamamlanamadı.");}
        if(seen[0]!=artifact.expectedStepCount())throw new IllegalArgumentException("SQL çıktısının kayıt sayısı planla uyuşmuyor.");
        source.verifyUnchanged();return artifact;
    }
}
