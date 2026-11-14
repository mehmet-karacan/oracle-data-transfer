package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.codec.*;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.oracle.*;
import datatransfer.profile.ValidationIssue;
import java.sql.*;
import java.io.IOException;
import java.util.*;

/**
 * Oracle Data Transfer eşlemesinden sonra bilinen anahtar değerlerini mevcut transaction içinde hedefle karşılaştırır.
 * INSERT sonucunu bekleyen anahtarın son kontrolü veritabanına aittir. Bu sorgular kayıt kilidi veya DML çalıştırmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class MappedConflictChecker {
    private final OracleSession session;
    private final KeyMappingStore store;
    private final OracleTextRules text;
    private final OracleValueCodec codec=new OracleValueCodec();
    /** Hedef kimliği ve metadata özetini doğrular, karakter kümesi kurallarını aynı oturumdan okur. */
    public MappedConflictChecker(OracleSession session,KeyMappingStore store)throws SQLException,IOException {
        this.session=Objects.requireNonNull(session);this.store=Objects.requireNonNull(store);
        var metadata=new OracleMetadataReader().inspect(session,store.plan().profile(),MetadataSide.TARGET);
        if(!new PreviewHashes().metadata(metadata).equals(store.plan().preview().metadataHash()))throw new IllegalArgumentException("Dönüşmüş anahtar kontrolünden önce hedef değişti.");
        text=OracleTextRules.read(session.connection());
    }
    /** Bilinen PK ve unique tuple'lar için çakışan gerçek hedef kayıtlarını döndürür. */
    public List<KeyConflict> check(TargetRow row)throws SQLException {
        var decision=store.scope(row.source());var definition=store.definition(row.source());var table=store.table(row.source());
        if(!row.table().equals(definition.target())||row.action()!=decision.action())throw new IllegalArgumentException("Dönüşmüş kayıt planın kapsamıyla uyuşmuyor.");
        var conflicts=new ArrayList<KeyConflict>();
        for(var rule:rules(table)) {
            if(!Collections.disjoint(rule.columns(),row.pendingColumns()))continue;
            var values=new LinkedHashMap<String,EncodedValue>();
            for(String name:rule.columns()) {
                var value=row.values().get(name);var column=table.columns().get(name);
                if(value==null||value.lob()!=null)throw new IllegalArgumentException("Dönüşmüş unique tuple değeri eksik.");
                if(OracleKeyComparison.isText(value.type()))value=new EncodedValue(value.type(),text.pad(value.value(),column),value.zoneId());values.put(name,value);
            }
            if(values.values().stream().allMatch(v->v.value()==null))continue;
            var predicates=new ArrayList<String>();var parameters=new ArrayList<String>();
            for(var entry:values.entrySet()) {
                String expression=OracleIdentifier.quote(entry.getKey());
                if(OracleKeyComparison.isText(entry.getValue().type()))expression+=" COLLATE "+OracleKeyComparison.collation(table.columns().get(entry.getKey()).collation());
                if(entry.getValue().value()==null)predicates.add(expression+" IS NULL");else{predicates.add(expression+" = ?");parameters.add(entry.getKey());}
            }
            var keyColumns=definition.key().columns();String sql="SELECT "+String.join(",",keyColumns.stream().map(OracleIdentifier::quote).toList())+" FROM "+OracleIdentifier.quote(row.table().owner())+"."+OracleIdentifier.quote(row.table().name())+" WHERE "+String.join(" AND ",predicates);
            try(var query=session.connection().prepareStatement(sql)) {
                query.setQueryTimeout(30);query.setMaxRows(3);query.setFetchSize(3);
                for(int i=0;i<parameters.size();i++){String name=parameters.get(i);try(var bind=codec.decode(values.get(name),table.columns().get(name))){bind.bind(query,i+1);}}
                try(var results=query.executeQuery()) {
                    while(results.next()) {
                        var keyValues=new ArrayList<OracleValue>();
                        for(int i=0;i<keyColumns.size();i++){var value=codec.encode(results,i+1,table.columns().get(keyColumns.get(i)));keyValues.add(new OracleValue(value.type(),value.value()));}
                        var target=new TargetRowId(row.table(),new KeyTuple(keyColumns,keyValues));
                        if((decision.action()==DecisionAction.UPDATE||decision.action()==DecisionAction.SKIP_REUSE)&&sameKey(target.key(),decision.target().key()))continue;
                        conflicts.add(new KeyConflict(row.source(),target,rule));
                    }
                }
            } catch(SQLException error){throw new SQLException("Dönüşmüş anahtar sorgusu başarısız. Oracle kodu: "+error.getErrorCode(),error.getSQLState(),error.getErrorCode());}
        }
        return List.copyOf(conflicts);
    }
    /** Bilinen dönüşmüş değerler başka bir hedef kayda aitse iş DML'inden önce hata verir. */
    public void requireNoConflicts(TargetRow row)throws SQLException {
        if(!check(row).isEmpty())throw new PlanValidationException(List.of(new ValidationIssue("MAPPED_UNIQUE_COLLISION","$.rows","Dönüşmüş anahtar veya unique değer başka bir hedef kaydıyla çakışıyor.")));
    }
    private List<MatchRule> rules(TableMetadata table) {
        var rules=new LinkedHashMap<List<String>,MatchRule>();
        for(var constraint:table.constraints())if(constraint.enabled()&&Set.of("P","U").contains(constraint.type()))rules.putIfAbsent(constraint.columns(),new MatchRule(constraint.type().equals("P")?MatchRule.Kind.PRIMARY_KEY:MatchRule.Kind.UNIQUE_CONSTRAINT,constraint.owner(),constraint.name(),constraint.columns()));
        for(var index:table.indexes())if(index.unique()) {
            if(index.expressionBased()||!"VALID".equals(index.status())||!table.columns().keySet().containsAll(index.columns()))throw new IllegalArgumentException("Unique indeks güvenilir biçimde sorgulanamıyor.");
            rules.putIfAbsent(index.columns(),new MatchRule(MatchRule.Kind.UNIQUE_INDEX,index.owner(),index.name(),index.columns()));
        }
        return List.copyOf(rules.values());
    }
    private boolean sameKey(KeyTuple first,KeyTuple second) {
        if(!first.columns().equals(second.columns()))return false;
        for(int i=0;i<first.values().size();i++) {
            var a=first.values().get(i);var b=second.values().get(i);
            if(!KeyMappingStore.canonical(new EncodedValue(a.type(),a.value(),null)).equals(KeyMappingStore.canonical(new EncodedValue(b.type(),b.value(),null))))return false;
        }
        return true;
    }
}
