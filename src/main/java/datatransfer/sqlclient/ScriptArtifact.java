package datatransfer.sqlclient;

import datatransfer.archive.VerifiedPackage;
import datatransfer.codec.*;
import datatransfer.decision.*;
import datatransfer.mapping.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.conflict.TargetRowId;
import java.io.IOException;
import java.util.*;

/**
 * Oracle Data Transfer SQL çıktısını onaylı plana, doğrulanmış pakete ve sabit ID eşlemelerine bağlar.
 * Açık kayıtları topluca tutmaz. Her işlem gerektiğinde şifreli paketten yeniden okunarak oluşturulur.
 * Paket çağıran tarafından açık tutulmalıdır. Üretilen SQL hassas veri içerir ve loglanmamalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ScriptArtifact {
    private final ExecutionPlan plan;private final KeyMappingStore mappings;private final VerifiedPackage source;private final OracleTextRules text;
    private final List<SourceRowId> operations,preflights;private final Map<SourceRowId,Integer> positions=new HashMap<>();
    private final Map<TableId,TableProfile> definitions=new HashMap<>();private final ReferenceRewriter rewriter=new ReferenceRewriter();
    private final String marker="ODT_"+UUID.randomUUID().toString().replace("-","");
    ScriptArtifact(ExecutionPlan plan,KeyMappingStore mappings,VerifiedPackage source,OracleTextRules text)throws IOException {
        this.plan=plan;this.mappings=mappings;this.source=source;this.text=text;
        var order=new DependencyOrder().order(plan);var ids=new ArrayList<>(order.reused());order.groups().forEach(g->ids.addAll(g.rows()));operations=List.copyOf(ids);
        for(int index=0;index<operations.size();index++)positions.put(operations.get(index),index);
        plan.profile().tables().forEach(t->definitions.put(t.table(),t));
        var existing=new ArrayList<SourceRowId>();var sortKeys=new HashMap<SourceRowId,String>();var json=new com.fasterxml.jackson.databind.ObjectMapper();
        for(var entry:plan.rows().entrySet())if(entry.getValue().action()==DecisionAction.UPDATE||entry.getValue().action()==DecisionAction.SKIP_REUSE) {
            existing.add(entry.getKey());sortKeys.put(entry.getKey(),json.writeValueAsString(entry.getValue().target().key()));
        }
        existing.sort(Comparator.comparing((SourceRowId id)->plan.rows().get(id).target().table().owner()).thenComparing(id->plan.rows().get(id).target().table().name()).thenComparing(sortKeys::get));
        preflights=List.copyOf(existing);
    }
    /** Bütün SQL parçalarının bağlı olduğu karar planı özetini verir. */
    public String planHash(){return plan.hash();}
    /** Dışlanan kayıtlar çıkarıldıktan sonra yürütülecek kayıt sırasını verir. */
    public List<SourceRowId> operations(){return operations;}
    /** Beklenen kayıt işlemi sayısını verir. Kilit ve son kontrol sorguları bu sayıdan ayrıdır. */
    public int expectedStepCount(){return operations.size();}
    /** Mevcut hedefleri tablo ve gerçek anahtar sırasıyla kilitleyecek kayıt listesini verir. */
    public List<SourceRowId> preflightOrder(){return preflights;}
    /** Uygulama öncesi ve commit öncesi bütün paket içeriğinin aynı olduğunu tekrar doğrular. */
    public void verifyUnchanged()throws IOException {source.verifyUnchanged();}
    SqlScriptStep preflight(SourceRowId id) {
        var decision=plan.rows().get(id);
        if(decision==null||decision.action()!=DecisionAction.UPDATE&&decision.action()!=DecisionAction.SKIP_REUSE)throw new IllegalArgumentException("SQL ön görüntüsü mevcut kayıt kararı gerektirir.");
        var definition=definitions.get(id.table());var metadata=plan.preview().target().tables().get(definition.target());
        var values=plan.matches().get(id).candidates().getFirst().preimage();var references=new LinkedHashMap<String,EncodedValue>();
        plan.keyRows().get(id).values().keySet().forEach(name->references.put(name,values.get(name)));
        var expected=new TargetRow(id,definition.target(),decision.action(),values,Set.of(),Set.of(),decision.target().key(),references);
        var names=definition.columns().stream().filter(ColumnRule::included).map(ColumnRule::name).sorted().toList();
        String stepMarker=marker+"_BEFORE_"+positions.get(id);
        String sql=new SqlRowReader(metadata,text).render(decision.target(),names,true,stepMarker);
        return new SqlScriptStep(expected,metadata,names.stream().map(metadata.columns()::get).toList(),Set.of(),text,sql,stepMarker,plan.profile().limits().maxRowBytes());
    }
    SqlScriptStep operation(SourceRowId id)throws IOException {
        if(!positions.containsKey(id))throw new IllegalArgumentException("SQL işlemi aktif plan kapsamı dışında.");
        return operation(source.readRow(id));
    }
    TargetRow expected(SourceRowId id)throws IOException {
        if(!positions.containsKey(id))throw new IllegalArgumentException("SQL eşlemesi aktif kapsam dışında.");
        return rewriter.rewrite(source.readRow(id),mappings);
    }
    String checkKeys(TargetRow row){return SqlUniqueCheck.render(row,plan.preview().target().tables().get(row.table()),text);}
    /** Bağımsız çıktıda da aynı sabit eşlemeyi kullanan iş DML'ini verir. Okuma protokolü veya commit eklemez. */
    String mutation(SourceRowId id)throws IOException {
        var row=expected(id);var metadata=plan.preview().target().tables().get(row.table());
        return mutation(row,metadata,new SqlRowReader(metadata,text));
    }
    SqlScriptStep operation(RowEnvelope row) {
        Integer position=positions.get(row.id());if(position==null)throw new IllegalArgumentException("SQL işlemi aktif plan kapsamı dışında.");
        var expected=rewriter.rewrite(row,mappings);var definition=definitions.get(row.id().table());var metadata=plan.preview().target().tables().get(definition.target());
        var names=definition.columns().stream().filter(ColumnRule::included).map(ColumnRule::name).sorted().toList();var columns=names.stream().map(metadata.columns()::get).toList();
        var generated=new HashSet<>(expected.pendingColumns());
        if(expected.action()==DecisionAction.UPDATE)generated.addAll(OracleUpdatePolicy.columns(plan.profile(),plan.preview().target(),row.id().table()));
        String stepMarker=marker+"_STEP_"+position;
        var reader=new SqlRowReader(metadata,text);var target=new TargetRowId(expected.table(),expected.key());
        String sql=checkKeys(expected)+mutation(expected,metadata,reader)+reader.render(target,names,false,stepMarker);
        return new SqlScriptStep(expected,metadata,columns,generated,text,sql,stepMarker,plan.profile().limits().maxRowBytes());
    }
    private String mutation(TargetRow row,TableMetadata metadata,SqlRowReader reader) {
        if(row.action()==DecisionAction.SKIP_REUSE)return "";
        var names=row.writeColumns().stream().sorted().toList();if(names.isEmpty())throw new IllegalArgumentException("SQL yazma kolonları boş.");
        var literals=new OracleSqlLiteral();var values=new ArrayList<String>();
        for(String name:names) {
            var value=row.values().get(name);var column=metadata.columns().get(name);
            if(OracleKeyComparison.isText(value.type()))text.validate(value.value(),column);
            values.add(literals.render(value,column));
        }
        String qualified=OracleIdentifier.quote(row.table().owner())+"."+OracleIdentifier.quote(row.table().name());String dml;
        if(row.action()==DecisionAction.UPDATE) {
            var assignments=new ArrayList<String>();for(int index=0;index<names.size();index++)assignments.add(OracleIdentifier.quote(names.get(index))+" = "+values.get(index));
            dml="UPDATE "+qualified+" SET\n"+String.join(",\n",assignments)+"\nWHERE "+reader.predicate(new TargetRowId(row.table(),row.key()))+";\n";
        } else if(row.action()==DecisionAction.INSERT_NEW||row.action()==DecisionAction.INSERT_PRESERVE)
            dml="INSERT INTO "+qualified+" (\n"+String.join(",\n",names.stream().map(OracleIdentifier::quote).toList())+"\n) VALUES (\n"+String.join(",\n",values)+"\n);\n";
        else throw new IllegalArgumentException("SQL eylemi desteklenmiyor.");
        return "BEGIN\n"+dml+"IF SQL%ROWCOUNT <> 1 THEN RAISE_APPLICATION_ERROR(-20981,'ODT_ROW_COUNT'); END IF;\nEND;\n/\n";
    }
    ExecutionPlan plan(){return plan;}
    KeyMappingStore mappings(){return mappings;}
    @Override public String toString(){return "ScriptArtifact[planHash="+plan.hash()+", operationCount="+operations.size()+"]";}
}
