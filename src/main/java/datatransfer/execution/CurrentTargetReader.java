package datatransfer.execution;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.codec.*;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.profile.ValidationIssue;
import java.io.*;
import java.sql.*;
import java.util.*;

/**
 * Oracle Data Transfer uygulama oturumundaki hedef kaydı okur ve eski ön görüntüyle karşılaştırır.
 * İstenirse satırı kilitler. Transaction başlatma, commit, rollback ve oturum kapatma çağırana aittir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class CurrentTargetReader {
    private final OracleSession session;
    private final ExecutionPlan plan;
    private final OracleTextRules text;
    private final OracleValueCodec codec=new OracleValueCodec();
    private final com.fasterxml.jackson.databind.ObjectMapper json=new com.fasterxml.jackson.databind.ObjectMapper();
    private final Map<TargetRowId,Map<String,EncodedValue>> preimages=new HashMap<>();
    /** Canlı hedef kimliğini ve metadata özetini doğrular. Autocommit kapalı bağlantı gerektirir. */
    public CurrentTargetReader(OracleSession session,ExecutionPlan plan)throws SQLException,IOException {
        this.session=Objects.requireNonNull(session);this.plan=Objects.requireNonNull(plan);requireTransaction();
        var current=new OracleMetadataReader().inspect(session,plan.profile(),MetadataSide.TARGET);
        if(!new PreviewHashes().metadata(current).equals(plan.preview().metadataHash()))throw new IllegalArgumentException("Uygulama öncesinde hedef kimliği veya metadata değişti.");
        text=OracleTextRules.read(session.connection());
        for(var entry:plan.rows().entrySet())if(entry.getValue().action()==DecisionAction.UPDATE||entry.getValue().action()==DecisionAction.SKIP_REUSE)
            for(var candidate:plan.matches().get(entry.getKey()).candidates()) {
                var previous=preimages.putIfAbsent(candidate.target(),candidate.preimage());
                if(previous!=null&&!previous.equals(candidate.preimage()))throw new IllegalArgumentException("Aynı hedef için farklı ön görüntüler var.");
            }
    }
    /** Planın hedef tablosundaki tek kaydı mevcut transaction görüntüsünden okur. Kilit en çok 30 saniye bekler. */
    public Optional<Map<String,EncodedValue>> read(TargetRowId target,boolean lock)throws SQLException,IOException {
        return readSelected(target,lock,null);
    }
    /** Tek kaynak profilinin kolon seçimini okur. Aynı hedefe yönelen başka profillerin kolonlarını son görüntüye katmaz. */
    Optional<Map<String,EncodedValue>> read(TargetRowId target,boolean lock,Set<String> columns)throws SQLException,IOException {
        return readSelected(target,lock,Objects.requireNonNull(columns));
    }
    private Optional<Map<String,EncodedValue>> readSelected(TargetRowId target,boolean lock,Set<String> selected)throws SQLException,IOException {
        requireTransaction();
        var definitions=plan.profile().tables().stream().filter(t->t.target().equals(target.table())).toList();
        if(definitions.stream().noneMatch(t->t.key().columns().equals(target.key().columns())))throw new IllegalArgumentException("Hedef tablo veya anahtar şekli plan kapsamı dışında.");
        var table=plan.preview().target().tables().get(target.table());var names=new TreeSet<String>();
        if(selected==null)definitions.forEach(d->d.columns().stream().filter(ColumnRule::included).forEach(c->names.add(c.name())));
        else {
            boolean allowed=definitions.stream().filter(d->d.key().columns().equals(target.key().columns())).anyMatch(d->{var included=new HashSet<String>();d.columns().stream().filter(ColumnRule::included).forEach(c->included.add(c.name()));return included.equals(selected);});
            if(!allowed)throw new IllegalArgumentException("Hedef kolon seçimi planın kaynak profiline ait değil.");names.addAll(selected);
        }
        var columns=List.copyOf(names);
        var predicates=new ArrayList<String>();var values=new ArrayList<EncodedValue>();
        for(int i=0;i<target.key().columns().size();i++) {
            String name=target.key().columns().get(i);var column=table.columns().get(name);var key=target.key().values().get(i);
            String expression=OracleIdentifier.quote(name);var value=new EncodedValue(key.type(),key.value(),null);
            if(OracleKeyComparison.isText(key.type())){expression+=" COLLATE "+OracleKeyComparison.collation(column.collation());value=new EncodedValue(key.type(),text.pad(key.value(),column),null);}
            predicates.add(expression+" = ?");values.add(value);
        }
        String sql="SELECT "+String.join(",",columns.stream().map(OracleIdentifier::quote).toList())+" FROM "+OracleIdentifier.quote(target.table().owner())+"."+OracleIdentifier.quote(target.table().name())
            +" WHERE "+String.join(" AND ",predicates)+(lock?" FOR UPDATE WAIT 30":"");
        try(var statement=session.connection().prepareStatement(sql)) {
            statement.setQueryTimeout(lock?35:30);statement.setFetchSize(1);statement.setMaxRows(2);
            for(int i=0;i<values.size();i++)try(var bind=codec.decode(values.get(i),table.columns().get(target.key().columns().get(i)))){bind.bind(statement,i+1);}
            try(var rows=statement.executeQuery()) {
                if(!rows.next())return Optional.empty();var result=new LinkedHashMap<String,EncodedValue>();long scalarBytes=0,lobBytes=0;
                for(int i=0;i<columns.size();i++) {
                    String name=columns.get(i);var value=codec.encode(rows,i+1,table.columns().get(name),type->new FingerprintWrite(),plan.profile().limits().maxLobBytes());
                    scalarBytes+=json.writeValueAsBytes(name).length+json.writeValueAsBytes(value).length+2;
                    if(value.lob()!=null)lobBytes=Math.addExact(lobBytes,value.lob().byteLength());
                    if(scalarBytes>plan.profile().limits().maxRowBytes()||scalarBytes+lobBytes>plan.profile().limits().maxUncompressedBytes())throw new IOException("Hedef kaydı okuma boyut sınırını aşıyor.");
                    result.put(name,value);
                }
                if(rows.next())throw new SQLException("Hedef anahtarı birden çok kayıt döndürdü.");
                var actualKey=new KeyTuple(target.key().columns(),target.key().columns().stream().map(c->{var value=result.get(c);return new OracleValue(value.type(),value.value());}).toList());
                new RowJsonCodec().encode(new RowEnvelope(1,new SourceRowId(SourceDatabaseIdentity.from(plan.preview().target().identity()),target.table(),actualKey),result),plan.profile().limits().maxRowBytes());
                return Optional.of(Collections.unmodifiableMap(result));
            }
        } catch(SQLException error){throw new SQLException("Güncel hedef kaydı okunamadı. Oracle kodu: "+error.getErrorCode(),error.getSQLState(),error.getErrorCode());}
    }
    /** Plandaki mevcut hedefi kilitler ve bütün seçilmiş ön görüntü kolonlarını LOB içeriği dahil doğrular. */
    public Map<String,EncodedValue> lockAndVerify(MatchCandidate expected)throws SQLException,IOException {
        if(!expected.preimage().equals(preimages.get(expected.target())))throw new IllegalArgumentException("Ön görüntü planın mevcut hedef kararına bağlı değil.");
        var actual=read(expected.target(),true,expected.preimage().keySet()).orElseThrow(this::stale);var selected=new LinkedHashMap<String,EncodedValue>();
        for(var entry:expected.preimage().entrySet()) {
            var value=actual.get(entry.getKey());if(value==null||ColumnDiff.between(expected.target(),entry.getKey(),entry.getValue(),value).isPresent())throw stale();selected.put(entry.getKey(),value);
        }
        return Collections.unmodifiableMap(selected);
    }
    private void requireTransaction()throws SQLException {if(session.connection().getAutoCommit())throw new IllegalArgumentException("Hedef okuma autocommit kapalı uygulama oturumu gerektirir.");}
    private PlanValidationException stale(){return new PlanValidationException(List.of(new ValidationIssue("STALE_TARGET_PREIMAGE","$.rows","Önizlemedeki hedef kaydı silinmiş veya değişmiş. Yeni önizleme gerekir.")));}
    /**
     * Hedef LOB içeriğini kalıcı açık dosyaya yazmadan uzunluk ve SHA-256 hesabına iletir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class FingerprintWrite implements LobWrite {
        @Override public OutputStream output(){return OutputStream.nullOutputStream();}
        @Override public String finish(){return "target-fingerprint";}
        @Override public void close(){}
    }
}
