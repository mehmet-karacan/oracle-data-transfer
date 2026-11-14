package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.codec.EncodedValue;
import datatransfer.conflict.*;
import datatransfer.profile.*;
import java.util.*;

/**
 * Oracle Data Transfer kayıt kararının hedef seçimini, güncelleme kolonlarını ve NULL izinlerini denetler.
 * Bu denetim tek başına yükleme izni vermez. Paket bağları, bağımlılıklar ve dönüşmüş unique değerler ayrıca doğrulanmalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class DecisionRules {
    /** Doğrulanmış önizleme ve paket kaydını karşılaştırır. Referans verilen unique kolonlar hedef metadata keşfinden gelmelidir. */
    public ValidationResult check(RowPreview preview,RowEnvelope incoming,RowDecision decision,TableProfile definition,TableMetadata target,Set<List<String>> referencedUniqueKeys) {
        Objects.requireNonNull(preview);Objects.requireNonNull(incoming);Objects.requireNonNull(decision);Objects.requireNonNull(definition);Objects.requireNonNull(target);Objects.requireNonNull(referencedUniqueKeys);
        var issues=new ArrayList<ValidationIssue>();
        if(!decision.source().equals(preview.match().source())||!decision.source().equals(incoming.id())||!incoming.id().table().equals(definition.table())||!target.table().equals(definition.target())) {
            issue(issues,"SOURCE_SCOPE_MISMATCH","Karar, paket ve profil aynı kayda ait olmalıdır.");return new ValidationResult(issues);
        }
        boolean update=decision.action()==DecisionAction.UPDATE;
        boolean reuse=decision.action()==DecisionAction.SKIP_REUSE;
        if(!update&&(!decision.updateColumns().isEmpty()||!decision.nullOverwriteColumns().isEmpty()))issue(issues,"UNEXPECTED_UPDATE_OPTIONS","Kolon seçimleri yalnız güncelleme kararında kullanılabilir.");
        if(!decision.updateColumns().containsAll(decision.nullOverwriteColumns()))issue(issues,"INVALID_NULL_OVERWRITE_COLUMNS","NULL izni yalnız seçilmiş güncelleme kolonlarına verilebilir.");
        if(!update&&!reuse&&decision.target()!=null)issue(issues,"UNEXPECTED_TARGET","Bu karar mevcut hedef kaydını seçemez.");
        if(decision.action()==DecisionAction.SKIP_EXCLUDE)return new ValidationResult(issues);
        if(preview.match().status()==MatchResolution.Status.AMBIGUOUS)issue(issues,"AMBIGUOUS_MATCH","Belirsiz hedef eşleşmesi çözülmeden kayıt kullanılamaz.");
        MatchCandidate selected=null;
        if(update||reuse) {
            if(preview.match().status()!=MatchResolution.Status.VERIFIED)issue(issues,"VERIFIED_MATCH_REQUIRED","Mevcut kaydı kullanmak için doğrulanmış iş eşleşmesi gerekir.");
            var targets=new HashSet<TargetRowId>();for(var candidate:preview.match().candidates())targets.add(candidate.target());
            if(decision.target()==null||targets.size()!=1||!targets.contains(decision.target()))issue(issues,"TARGET_MISMATCH","Seçilen hedef önizlemedeki tek doğrulanmış kayıt olmalıdır.");
            else selected=preview.match().candidates().getFirst();
        }
        if(decision.action()==DecisionAction.INSERT_PRESERVE) {
            if(preview.match().candidates().stream().anyMatch(c->c.rule().columns().equals(definition.key().columns())))issue(issues,"PRESERVE_COLLISION","Korunacak kaynak anahtarı hedefte zaten var.");
            boolean generated=definition.key().columns().stream().anyMatch(c->target.columns().get(c)!=null&&target.columns().get(c).identity())
                ||target.triggers().stream().anyMatch(t->t.enabled()&&definition.key().columns().stream().anyMatch(t.writtenColumns()::contains));
            if(generated)issue(issues,"GENERATED_KEY_PRESERVE","Hedefin ürettiği anahtar kaynak değeriyle korunamaz.");
        }
        if(decision.action()==DecisionAction.INSERT_NEW&&definition.idStrategy().type()==IdStrategyType.PRESERVE)issue(issues,"NEW_ID_UNAVAILABLE","Profil yeni bağımsız anahtar üretimini tanımlamıyor.");
        if(update)checkUpdate(incoming,decision,definition,target,referencedUniqueKeys,selected,issues);
        return new ValidationResult(issues);
    }
    private void checkUpdate(RowEnvelope incoming,RowDecision decision,TableProfile definition,TableMetadata target,Set<List<String>> referenced,MatchCandidate selected,List<ValidationIssue> issues) {
        if(decision.updateColumns().isEmpty())issue(issues,"UPDATE_COLUMNS_REQUIRED","Güncellenecek kolonlar açıkça seçilmelidir.");
        var protectedColumns=new HashSet<>(definition.key().columns());referenced.forEach(protectedColumns::addAll);
        target.constraints().stream().filter(c->c.type().equals("P")).forEach(c->protectedColumns.addAll(c.columns()));
        var included=new HashSet<String>();definition.columns().stream().filter(ColumnRule::included).map(ColumnRule::name).forEach(included::add);
        for(String name:decision.updateColumns()) {
            var column=target.columns().get(name);
            if(!included.contains(name)||!incoming.values().containsKey(name)||column==null||column.virtualColumn()||column.identity()||definition.columns().stream().anyMatch(c->c.name().equals(name)&&(c.targetGenerated()||c.targetGeneratedOnUpdate()))) {
                issue(issues,"INVALID_UPDATE_COLUMN","Seçilen kolon taşınabilir ve hedefte yazılabilir olmalıdır.");continue;
            }
            if(protectedColumns.contains(name))issue(issues,"PROTECTED_UPDATE_COLUMN","PK, kayıt kimliği ve referans verilen unique anahtarlar güncellenemez.");
            if(selected!=null&&isNull(incoming.values().get(name))&&!isNull(selected.preimage().get(name))&&!decision.nullOverwriteColumns().contains(name))
                issue(issues,"NULL_OVERWRITE_REQUIRED","Hedefteki dolu değeri NULL yapmak için açık kolon izni gerekir.");
        }
        for(var constraint:target.constraints())if(constraint.type().equals("R")&&constraint.columns().stream().anyMatch(decision.updateColumns()::contains)
            &&!decision.updateColumns().containsAll(constraint.columns()))issue(issues,"PARTIAL_FK_UPDATE","Birleşik FK güncellemesinde bütün ilişki kolonları birlikte seçilmelidir.");
    }
    private boolean isNull(EncodedValue value){return value!=null&&value.value()==null&&value.lob()==null;}
    private void issue(List<ValidationIssue> issues,String code,String message){issues.add(new ValidationIssue(code,"$.decisions",message));}
}
