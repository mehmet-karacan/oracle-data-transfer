package datatransfer.conflict;

import datatransfer.model.*;
import datatransfer.codec.*;
import datatransfer.oracle.*;
import java.io.*;
import java.sql.*;
import java.util.*;

/**
 * Oracle Data Transfer hedef adaylarını tek SCN üzerinde bind sorgularıyla okur.
 * İş verisi yazmaz, sequence tüketmez ve paylaşılan oturumu kapatmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class TargetSnapshotReader implements AutoCloseable {
    private final OracleSession session;
    private final long scn;
    private final OracleTextRules text;
    private final OracleValueCodec codec=new OracleValueCodec();
    private boolean closed;
    private TargetSnapshotReader(OracleSession session,long scn,OracleTextRules text){this.session=session;this.scn=scn;this.text=text;}
    /** Hedef okumalarının ortak SCN değerini ve karakter kümesini salt okunur alır. */
    static TargetSnapshotReader open(OracleSession session)throws SQLException {
        try(var snapshot=OracleSnapshotReader.open(session)) {
            return new TargetSnapshotReader(session,snapshot.scn(),OracleTextRules.read(session.connection()));
        }
    }
    /** Önizlemenin hangi hedef görüntüsünü kullandığını verir. */
    long scn(){return scn;}
    /**
     * Aynı tablonun en fazla 64 kaydını karşılaştırır. Bütün kurallar aynı dolu sayısal PK'yı kullanıyorsa
     * tek bind sorgusu açar. Diğer anahtar ve collation biçimleri kayıt bazındaki doğrulanmış yolu kullanır.
     */
    Map<SourceRowId,List<MatchCandidate>> matchBatch(TableProfile definition,TableMetadata table,List<RowEnvelope> sources,LobSource lobs,TransferLimits limits)throws SQLException,IOException {
        if(closed)throw new IllegalStateException("Hedef okuyucusu kapalı.");
        if(sources.isEmpty()||sources.size()>64||sources.stream().map(RowEnvelope::id).distinct().count()!=sources.size())
            throw new IllegalArgumentException("Hedef okuma grubu geçersiz.");
        var result=new LinkedHashMap<SourceRowId,List<MatchCandidate>>();
        var matchingRules=rules(definition,table);var keyColumns=definition.key().columns();
        boolean numericPrimary=matchingRules.stream().anyMatch(r->r.kind()==MatchRule.Kind.PRIMARY_KEY)
            &&matchingRules.stream().allMatch(r->r.columns().equals(keyColumns))
            &&keyColumns.stream().allMatch(name->table.columns().get(name)!=null&&"NUMBER".equals(table.columns().get(name).dataType())&&!table.columns().get(name).nullable())
            &&sources.size()*keyColumns.size()<=1000;
        if(!numericPrimary) {
            for(var source:sources)result.put(source.id(),match(definition,table,source,lobs,limits));
            return Collections.unmodifiableMap(result);
        }
        var columns=definition.columns().stream().filter(ColumnRule::included).map(ColumnRule::name).toList();
        var active=new LinkedHashMap<Integer,ValidatedValues>();
        for(int i=0;i<sources.size();i++) {
            var validated=validate(definition,table,sources.get(i),columns,lobs,limits);
            result.put(sources.get(i).id(),new ArrayList<>());
            if(Collections.disjoint(keyColumns,validated.unmatchable()))active.put(i,validated);
        }
        if(active.isEmpty()) {
            result.replaceAll((id,candidates)->List.of());
            return Collections.unmodifiableMap(result);
        }
        var branches=new ArrayList<String>();
        for(int index:active.keySet()) {
            var expressions=new ArrayList<String>();expressions.add(index+" odt_row");
            for(int k=0;k<keyColumns.size();k++)expressions.add("? odt_key"+k);
            branches.add("SELECT "+String.join(",",expressions)+" FROM DUAL");
        }
        var joins=new ArrayList<String>();
        for(int k=0;k<keyColumns.size();k++)joins.add("t."+OracleIdentifier.quote(keyColumns.get(k))+" = r.odt_key"+k);
        String sql="SELECT r.odt_row,"+String.join(",",columns.stream().map(c->"t."+OracleIdentifier.quote(c)).toList())
            +" FROM "+OracleIdentifier.quote(table.table().owner())+"."+OracleIdentifier.quote(table.table().name())
            +" AS OF SCN ? t JOIN ("+String.join(" UNION ALL ",branches)+") r ON "+String.join(" AND ",joins);
        var images=new HashMap<TargetRowId,Map<String,EncodedValue>>();var counts=new int[sources.size()];
        try(var statement=session.connection().prepareStatement(sql)) {
            statement.setQueryTimeout(30);statement.setFetchSize(64);statement.setMaxRows(active.size()*2+1);statement.setLong(1,scn);
            int position=2;
            for(var input:active.values())for(String name:keyColumns) {
                try(var bind=codec.decode(input.values().get(name),table.columns().get(name))){bind.bind(statement,position++);}
            }
            try(var rows=statement.executeQuery()) {
                while(rows.next()) {
                    int index=rows.getInt(1);
                    if(rows.wasNull()||!active.containsKey(index)||++counts[index]>2)throw new IOException("Toplu anahtar sorgusunun hedef kapsamı geçersiz.");
                    var source=sources.get(index);var preimage=readPreimage(rows,1,columns,table,limits);
                    var key=new KeyTuple(keyColumns,keyColumns.stream().map(name->{var value=preimage.get(name);return new OracleValue(value.type(),value.value());}).toList());
                    new RowJsonCodec().encode(new RowEnvelope(1,new SourceRowId(source.id().source(),table.table(),key),preimage),limits.maxRowBytes());
                    var targetId=new TargetRowId(table.table(),key);var previous=images.putIfAbsent(targetId,Map.copyOf(preimage));
                    if(previous!=null&&!previous.equals(preimage))throw new IOException("Hedef ön görüntüsü tutarsız.");
                    for(var rule:matchingRules)result.get(source.id()).add(new MatchCandidate(targetId,rule,images.get(targetId)));
                }
            }
        } catch(SQLException error){throw new SQLException("Hedef çakışma sorgusu başarısız. Oracle kodu: "+error.getErrorCode(),error.getSQLState(),error.getErrorCode());}
        result.replaceAll((id,candidates)->List.copyOf(candidates));
        return Collections.unmodifiableMap(result);
    }
    /** Kaydı hedef tipinde doğrular ve bütün gerçek anahtar çakışmalarını sorgular. */
    List<MatchCandidate> match(TableProfile definition,TableMetadata table,RowEnvelope source,LobSource lobs,TransferLimits limits)throws SQLException,IOException {
        if(closed)throw new IllegalStateException("Hedef okuyucusu kapalı.");
        var columns=definition.columns().stream().filter(ColumnRule::included).map(ColumnRule::name).toList();
        var validated=validate(definition,table,source,columns,lobs,limits);
        var values=validated.values();var unmatchable=validated.unmatchable();
        var candidates=new ArrayList<MatchCandidate>();
        var images=new HashMap<TargetRowId,Map<String,EncodedValue>>();
        for(var rule:rules(definition,table)) {
            if(!Collections.disjoint(rule.columns(),unmatchable))continue;
            if(rule.columns().stream().allMatch(name->values.get(name).value()==null))continue;
            var predicates=new ArrayList<String>();var parameters=new ArrayList<String>();
            for(String name:rule.columns()) {
                var column=table.columns().get(name);String expression=OracleIdentifier.quote(name);
                if(isText(values.get(name).type()))expression+=" COLLATE "+constraintCollation(column.collation());
                if(values.get(name).value()==null)predicates.add(expression+" IS NULL");
                else {predicates.add(expression+" = ?");parameters.add(name);}
            }
            String sql="SELECT "+String.join(",",columns.stream().map(OracleIdentifier::quote).toList())+" FROM "
                +OracleIdentifier.quote(table.table().owner())+"."+OracleIdentifier.quote(table.table().name())+" AS OF SCN ? WHERE "+String.join(" AND ",predicates);
            try(var statement=session.connection().prepareStatement(sql)) {
                statement.setQueryTimeout(30);statement.setFetchSize(2);statement.setMaxRows(3);statement.setLong(1,scn);
                for(int i=0;i<parameters.size();i++) {
                    String name=parameters.get(i);
                    try(var bind=codec.decode(values.get(name),table.columns().get(name))){bind.bind(statement,i+2);}
                }
                int count=0;
                try(var rows=statement.executeQuery()) {
                    while(rows.next()) {
                        if(++count>2)throw new IOException("Anahtar sorgusu beklenenden fazla hedef döndürdü.");
                        var preimage=readPreimage(rows,0,columns,table,limits);
                        var keyValues=definition.key().columns().stream().map(name->{var value=preimage.get(name);return new OracleValue(value.type(),value.value());}).toList();
                        var key=new KeyTuple(definition.key().columns(),keyValues);
                        new RowJsonCodec().encode(new RowEnvelope(1,new SourceRowId(source.id().source(),table.table(),key),preimage),limits.maxRowBytes());
                        var targetId=new TargetRowId(table.table(),key);
                        var stored=images.putIfAbsent(targetId,Map.copyOf(preimage));
                        if(stored!=null&&!stored.equals(preimage))throw new IOException("Hedef ön görüntüsü tutarsız.");
                        candidates.add(new MatchCandidate(targetId,rule,stored==null?images.get(targetId):stored));
                    }
                }
            } catch(SQLException error){throw new SQLException("Hedef çakışma sorgusu başarısız. Oracle kodu: "+error.getErrorCode(),error.getSQLState(),error.getErrorCode());}
        }
        return List.copyOf(candidates);
    }
    private ValidatedValues validate(TableProfile definition,TableMetadata table,RowEnvelope source,List<String> columns,LobSource lobs,TransferLimits limits)throws SQLException,IOException {
        if(!definition.target().equals(table.table())||!definition.table().equals(source.id().table())
            ||!source.values().keySet().equals(new HashSet<>(columns)))throw new IllegalArgumentException("Hedef okuma kapsamı profil ile uyuşmuyor.");
        var values=new LinkedHashMap<String,EncodedValue>();var unmatchable=new HashSet<String>();
        var generated=new HashSet<String>();definition.columns().stream().filter(ColumnRule::targetGenerated).forEach(c->generated.add(c.name()));
        for(String name:columns) {
            var column=table.columns().get(name);var value=source.values().get(name);
            try(var bind=codec.decode(value,column,session.connection(),lobs,limits.maxLobBytes())) {
                values.put(name,normalize(value,column));
            } catch(IllegalArgumentException error) {
                if(!generated.contains(name))throw error;
                // Bu değer hedefe yazılmayacak. Hedef tipine sığmayan kaynak değeri eşleşme adayı da olamaz.
                values.put(name,value);unmatchable.add(name);
            }
        }
        return new ValidatedValues(values,unmatchable);
    }
    private Map<String,EncodedValue> readPreimage(ResultSet rows,int offset,List<String> columns,TableMetadata table,TransferLimits limits)throws SQLException,IOException {
        var preimage=new LinkedHashMap<String,EncodedValue>();long scalarBytes=0;
        var json=new com.fasterxml.jackson.databind.ObjectMapper();
        for(int i=0;i<columns.size();i++) {
            var value=codec.encode(rows,i+1+offset,table.columns().get(columns.get(i)),fingerprintSink(),limits.maxLobBytes());
            scalarBytes+=json.writeValueAsBytes(value).length+json.writeValueAsBytes(columns.get(i)).length+2;
            if(scalarBytes>limits.maxRowBytes())throw new IOException("Hedef ön görüntüsü satır sınırını aşıyor.");
            preimage.put(columns.get(i),value);
        }
        return preimage;
    }
    /**
     * Hedef tipinde doğrulanan değerleri ve üretilecek olduğu için eşleştirilemeyen kolonları bir okuma boyunca tutar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record ValidatedValues(Map<String,EncodedValue> values,Set<String> unmatchable){}
    /** Sabit uzunluklu metni hedefte saklanacak boşluklarla tamamlar. */
    EncodedValue normalize(EncodedValue value,ColumnMetadata column) {
        if(isText(value.type()))return new EncodedValue(value.type(),text.pad(value.value(),column),value.zoneId());
        return value;
    }
    private List<MatchRule> rules(TableProfile definition,TableMetadata table) {
        var result=new ArrayList<MatchRule>();
        for(var constraint:table.constraints())if(constraint.enabled()&&Set.of("P","U").contains(constraint.type())) {
            result.add(new MatchRule(constraint.type().equals("P")?MatchRule.Kind.PRIMARY_KEY:MatchRule.Kind.UNIQUE_CONSTRAINT,constraint.owner(),constraint.name(),constraint.columns()));
            if(constraint.validated()&&constraint.columns().equals(definition.matchColumns()))result.add(new MatchRule(MatchRule.Kind.BUSINESS_KEY,constraint.owner(),constraint.name(),constraint.columns()));
        }
        for(var index:table.indexes())if(index.unique()) {
            if(index.expressionBased()||!"VALID".equals(index.status()))throw new IllegalArgumentException("Unique indeksin güvenilir sorgulanması doğrulanamıyor.");
            if(!table.columns().keySet().containsAll(index.columns()))throw new IllegalArgumentException("Unique indeks kolonları görünmüyor.");
            result.add(new MatchRule(MatchRule.Kind.UNIQUE_INDEX,index.owner(),index.name(),index.columns()));
        }
        return result;
    }
    // Constraint kuralları pseudo collation için oturum NLS değerini değil sabit binary varyantını kullanır.
    static String constraintCollation(String name) {
        return OracleKeyComparison.collation(name);
    }
    private boolean isText(OracleType type){return Set.of(OracleType.CHAR,OracleType.NCHAR,OracleType.VARCHAR2,OracleType.NVARCHAR2).contains(type);}
    private LobSink fingerprintSink(){return type->new FingerprintWrite();}
    /** Bu okuyucunun kullanımını bitirir. Oturum çağırana aittir. */
    @Override public void close(){closed=true;}
    /**
     * Hedef LOB içeriğini saklamadan ortak kodlayıcının boyut ve özet hesabını kullanır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class FingerprintWrite implements LobWrite {
        @Override public OutputStream output(){return OutputStream.nullOutputStream();}
        @Override public String finish(){return "target-fingerprint";}
        @Override public void close(){}
    }
}
