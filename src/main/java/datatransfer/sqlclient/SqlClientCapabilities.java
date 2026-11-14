package datatransfer.sqlclient;

import datatransfer.conflict.PreviewHashes;
import datatransfer.decision.*;
import datatransfer.mapping.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.profile.ValidationIssue;
import java.io.IOException;
import java.util.*;

/**
 * Oracle Data Transfer karar planının SQL istemcisiyle uygulanabilecek sınırlı kapsamda olduğunu denetler.
 * Metadata değişimini, LOB kolonlarını, ekleme sonucunu bekleyen anahtarları ve kayıt döngülerini engeller.
 * SQL çalıştırmaz ve ID ayırmaz. Canlı son kontrol ve değer boyutu denetimi yürütme aşamasında tekrarlanır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class SqlClientCapabilities {
    /** Önizlemeye bağlı hedef metadata ve mevcut Oracle kuralları üzerinden güvenli engel listesi üretir. */
    public CapabilityReport check(ExecutionPlan plan,MetadataSnapshot metadata)throws IOException {
        Objects.requireNonNull(plan);var issues=new ArrayList<ValidationIssue>();
        if(metadata==null||metadata.side()!=MetadataSide.TARGET||!new PreviewHashes().metadata(metadata).equals(plan.preview().metadataHash())) {
            add(issues,"SQLCLIENT_METADATA_CHANGED","$","Hedef metadata onaylı planla aynı değil.");return new CapabilityReport(issues);
        }
        issues.addAll(new OracleCapabilities().check(metadata,plan.profile(),plan.preview().approvedTriggerHashes()).issues());
        if(!issues.isEmpty())return new CapabilityReport(issues);
        var actions=new HashMap<TableId,Set<DecisionAction>>();
        plan.rows().forEach((id,decision)->actions.computeIfAbsent(id.table(),ignored->EnumSet.noneOf(DecisionAction.class)).add(decision.action()));
        for(int index=0;index<plan.profile().tables().size();index++) {
            var definition=plan.profile().tables().get(index);var table=metadata.tables().get(definition.target());String path="$.tables["+index+"]";
            var active=actions.getOrDefault(definition.table(),Set.of());
            if(active.isEmpty()||active.equals(Set.of(DecisionAction.SKIP_EXCLUDE)))continue;
            for(var rule:definition.columns())if(rule.included()&&Set.of(OracleType.BLOB,OracleType.CLOB,OracleType.NCLOB).contains(rule.type()))
                add(issues,"SQLCLIENT_LOB_UNSUPPORTED",path+".columns","SQL istemcisi seçilmiş LOB kolonunu desteklemiyor.");
            boolean inserts=active.contains(DecisionAction.INSERT_NEW)||active.contains(DecisionAction.INSERT_PRESERVE);
            boolean updates=active.contains(DecisionAction.UPDATE);
            if(!inserts&&!updates)continue;
            var protectedColumns=new HashSet<>(definition.key().columns());protectedColumns.addAll(definition.matchColumns());
            table.constraints().stream().filter(c->Set.of("P","U","R").contains(c.type())).forEach(c->protectedColumns.addAll(c.columns()));
            table.indexes().stream().filter(IndexMetadata::unique).forEach(i->protectedColumns.addAll(i.columns()));
            for(var relation:plan.profile().relations()) {
                if(relation.from().equals(definition.table()))protectedColumns.addAll(relation.fromColumns());
                if(relation.to().equals(definition.table()))protectedColumns.addAll(relation.toColumns());
            }
            if(inserts) {
                var generated=OracleGeneratedColumns.forInsert(definition,table);
                if(!Collections.disjoint(generated,protectedColumns))add(issues,"SQLCLIENT_GENERATED_KEY",path,"SQL istemcisi ekleme sonucunda üretilen anahtarı desteklemiyor.");
            }
            for(var trigger:table.triggers())if(trigger.enabled()&&(inserts&&trigger.event().contains("INSERT")||updates&&trigger.event().contains("UPDATE"))) {
                if(!Collections.disjoint(trigger.writtenColumns(),protectedColumns))add(issues,"SQLCLIENT_KEY_TRIGGER",path,"SQL istemcisi anahtar veya ilişki değiştiren trigger'ı desteklemiyor.");
            }
        }
        try {
            if(new DependencyOrder().order(plan).groups().stream().anyMatch(OperationGroup::cyclic))
                add(issues,"SQLCLIENT_CYCLE_UNSUPPORTED","$.rows","SQL istemcisi kayıt döngüsünü desteklemiyor.");
        } catch(PlanValidationException failure) {issues.addAll(failure.issues());}
        return new CapabilityReport(issues);
    }
    private void add(List<ValidationIssue> issues,String code,String path,String message) {
        if(issues.stream().noneMatch(i->i.code().equals(code)&&i.path().equals(path)))issues.add(new ValidationIssue(code,path,message));
    }
}
