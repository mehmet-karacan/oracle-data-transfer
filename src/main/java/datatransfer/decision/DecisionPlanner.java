package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.codec.EncodedValue;
import datatransfer.conflict.*;
import datatransfer.archive.VerifiedPackage;
import datatransfer.profile.*;
import java.io.IOException;
import java.sql.SQLException;
import java.util.*;

/**
 * Oracle Data Transfer önizlemesi, açık operatör kararları ve doğrulanmış paketten değişmez uygulama planı kurar.
 * Veritabanına bağlanmaz ve ID üretmez. Çözülmemiş karar veya ilişki varken plan döndürmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class DecisionPlanner {
    /** Paket ve karar bağlarını doğrular, bağımlılıkları çözer ve eşleme aşamasına plan verir. */
    public ExecutionPlan build(Preview preview,DecisionSet choices,Profile profile,VerifiedPackage source)throws IOException,SQLException {
        source.verifyUnchanged();var issues=new ArrayList<>(new DecisionBindings().check(preview,choices).issues());
        if(!source.sha256().equals(preview.packageHash())||!source.manifest().profile().equals(profile)||!new PreviewHashes().profile(profile).equals(preview.profileHash()))issue(issues,"PACKAGE_PROFILE_CHANGED","Paket veya profil önizleme ile uyuşmuyor.");
        if(!source.rowIds().equals(preview.rows().keySet()))issue(issues,"PREVIEW_SCOPE_CHANGED","Önizleme kayıtları paket kapsamıyla uyuşmuyor.");
        var decisions=new LinkedHashMap<SourceRowId,RowDecision>();choices.rows().forEach(row->decisions.put(row.source(),row));
        for(var id:preview.rows().keySet())if(!decisions.containsKey(id))issue(issues,"DECISION_REQUIRED","Her paket kaydı için açık karar gereklidir.");
        for(var id:decisions.keySet())if(!preview.rows().containsKey(id))issue(issues,"UNKNOWN_DECISION","Karar paket dışında bir kayda ait.");
        require(issues);var definitions=new LinkedHashMap<TableId,TableProfile>();profile.tables().forEach(t->definitions.put(t.table(),t));
        var updateTables=new HashSet<TableId>();decisions.values().stream().filter(d->d.action()==DecisionAction.UPDATE).forEach(d->updateTables.add(d.source().table()));
        for(var table:updateTables)try{datatransfer.oracle.OracleUpdatePolicy.columns(profile,preview.target(),table);}
            catch(IllegalArgumentException error){issue(issues,"UPDATE_GENERATED_POLICY","UPDATE trigger üretimi açık audit izniyle ve korunacak kolonlarla uyuşmuyor.");}
        require(issues);
        var resolver=new MatchResolver();var matches=new LinkedHashMap<SourceRowId,MatchResolution>();var consumers=new LinkedHashMap<SourceRowId,List<MatchCandidate>>();
        for(var entry:preview.rows().entrySet()) {
            var id=entry.getKey();matches.put(id,resolver.resolve(id,entry.getValue().match().candidates()));
            if(Set.of(DecisionAction.SKIP_REUSE,DecisionAction.UPDATE).contains(decisions.get(id).action()))consumers.put(id,entry.getValue().match().candidates());
        }
        matches.putAll(resolver.resolveAll(consumers));
        var projections=projections(profile,source.manifest().sourceMetadata(),preview.target());var keys=new LinkedHashMap<SourceRowId,RowEnvelope>();
        source.forEachRow(row->{
            var definition=definitions.get(row.id().table());var table=preview.target().tables().get(definition.target());var decision=decisions.get(row.id());
            var protectedKeys=new HashSet<>(preview.references().protectedUniqueKeys(table));
            for(var relation:profile.relations())if(relation.kind()==RelationKind.LOGICAL) {
                boolean forward=relation.direction()==RelationDirection.CHILD_TO_PARENT;
                if((forward?relation.to():relation.from()).equals(definition.table()))protectedKeys.add(forward?relation.toColumns():relation.fromColumns());
                if(decision.action()==DecisionAction.UPDATE&&(forward?relation.from():relation.to()).equals(definition.table())) {
                    var columns=forward?relation.fromColumns():relation.toColumns();
                    if(!Collections.disjoint(columns,decision.updateColumns())&&!decision.updateColumns().containsAll(columns))issue(issues,"PARTIAL_FK_UPDATE","Mantıksal ilişki kolonları birlikte seçilmelidir.");
                }
            }
            issues.addAll(new DecisionRules().check(new RowPreview(matches.get(row.id()),preview.rows().get(row.id()).differences()),row,decision,definition,table,protectedKeys).issues());
            var projected=new LinkedHashMap<String,EncodedValue>();for(String name:projections.get(row.id().table())) {
                var value=row.values().get(name);if(value==null)throw new IllegalArgumentException("Paket anahtar veya ilişki kolonu eksik.");projected.put(name,value);
            }
            keys.put(row.id(),new RowEnvelope(1,row.id(),projected));
        });
        require(issues);var graph=DependencyGraph.build(profile,source.manifest().sourceMetadata(),keys);
        issues.addAll(new DependencyValidator().validate(graph,decisions).issues());
        validateTargetReferences(graph,keys,decisions,definitions,preview.target(),issues);require(issues);
        var changes=new PlanKeyAnalysis().analyze(keys,decisions,matches,definitions,preview.target(),graph,issues);require(issues);source.verifyUnchanged();
        return new ExecutionPlan(source.manifest().packageId(),profile,preview,choices,graph,decisions,keys,matches,changes);
    }
    private Map<TableId,Set<String>> projections(Profile profile,MetadataSnapshot source,MetadataSnapshot target) {
        var result=new LinkedHashMap<TableId,Set<String>>();
        for(var definition:profile.tables()) {
            var names=new LinkedHashSet<>(definition.key().columns());names.addAll(definition.matchColumns());
            for(var table:List.of(source.tables().get(definition.table()),target.tables().get(definition.target()))) {
                table.constraints().stream().filter(c->Set.of("P","U","R").contains(c.type())).forEach(c->names.addAll(c.columns()));
                table.indexes().stream().filter(IndexMetadata::unique).forEach(i->names.addAll(i.columns()));
            }
            result.put(definition.table(),names);
        }
        for(var relation:profile.relations()){result.get(relation.from()).addAll(relation.fromColumns());result.get(relation.to()).addAll(relation.toColumns());}
        return result;
    }
    private void validateTargetReferences(DependencyGraph graph,Map<SourceRowId,RowEnvelope> keys,Map<SourceRowId,RowDecision> decisions,Map<TableId,TableProfile> definitions,MetadataSnapshot target,List<ValidationIssue> issues) {
        var edges=new HashMap<SourceRowId,List<RowDependency>>();graph.edges().forEach(e->edges.computeIfAbsent(e.child(),ignored->new ArrayList<>()).add(e));
        for(var edge:graph.edges())if(edge.kind()==RelationKind.FOREIGN_KEY&&DependencyValidator.needsParent(decisions.get(edge.child()),edge.childColumns())) {
            var child=target.tables().get(definitions.get(edge.child().table()).target());var parent=definitions.get(edge.parent().table()).target();
            boolean found=child.constraints().stream().anyMatch(c->c.type().equals("R")&&c.enabled()&&c.validated()&&c.columns().equals(edge.childColumns())&&parent.equals(c.referencedTable())&&c.referencedColumns().equals(edge.parentColumns()));
            if(!found)issue(issues,"TARGET_REFERENCE_MISMATCH","Kaynak FK bağımlılığı hedefte aynı kolon ve parent eşlemesine sahip değil.");
        }
        for(var row:keys.values()) {
            var child=target.tables().get(definitions.get(row.id().table()).target());
            for(var fk:child.constraints())if(fk.type().equals("R")&&DependencyValidator.needsParent(decisions.get(row.id()),fk.columns())) {
                if(fk.columns().stream().anyMatch(c->row.values().get(c).value()==null))continue;
                boolean found=edges.getOrDefault(row.id(),List.of()).stream().anyMatch(e->e.childColumns().equals(fk.columns())&&definitions.get(e.parent().table()).target().equals(fk.referencedTable())&&e.parentColumns().equals(fk.referencedColumns()));
                if(!found)issue(issues,"TARGET_REFERENCE_NOT_MAPPED","Hedef FK için açık kaynak veya mantıksal parent eşlemesi bulunamadı.");
            }
        }
    }
    private void require(List<ValidationIssue> issues){if(!issues.isEmpty())throw new PlanValidationException(issues);}
    private void issue(List<ValidationIssue> issues,String code,String message){if(issues.stream().noneMatch(i->i.code().equals(code)))issues.add(new ValidationIssue(code,"$.rows",message));}
}
