package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.codec.*;
import datatransfer.decision.*;
import datatransfer.conflict.PreviewHashes;
import datatransfer.oracle.*;
import java.sql.*;
import java.io.IOException;
import java.util.*;

/**
 * Oracle Data Transfer planı için mevcut sequence üzerinden bağımsız anahtar ayırır.
 * İş kaydı eklemez veya commit yapmaz. Ayrılan sequence değerleri rollback ile geri verilmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class KeyAllocator {
    private final OracleSession session;
    private final KeyMappingStore store;
    /** İlk tahsisten önce canlı hedef kimliği ve metadata özetini planla karşılaştırır. */
    public KeyAllocator(OracleSession session,KeyMappingStore store)throws SQLException,IOException {
        this.session=Objects.requireNonNull(session);this.store=Objects.requireNonNull(store);
        if(session.connection().getAutoCommit())throw new IllegalArgumentException("Anahtar tahsisi autocommit kapalı oturum gerektirir.");
        var current=new OracleMetadataReader().inspect(session,store.plan().profile(),MetadataSide.TARGET);
        if(!new PreviewHashes().metadata(current).equals(store.plan().preview().metadataHash()))throw new IllegalArgumentException("Anahtar tahsisinden önce hedef metadata değişti.");
    }
    /** Kaynağın bağımsız anahtarını bir kez ayırır. Bileşik FK parçaları referans dönüşümünde çözülür. */
    public AllocationResult allocate(SourceRowId source)throws SQLException {
        var decision=store.scope(source);var previous=store.allocation(source);if(previous.isPresent())return previous.get();
        store.requireWritable();
        var definition=store.definition(source);var values=new LinkedHashMap<String,EncodedValue>();var pending=new LinkedHashSet<String>();
        if(decision.action()==DecisionAction.INSERT_NEW||decision.action()==DecisionAction.INSERT_PRESERVE)pending.addAll(OracleGeneratedColumns.forInsert(definition,store.table(source)));
        if(decision.action()==DecisionAction.UPDATE||decision.action()==DecisionAction.SKIP_REUSE) {
            var existing=store.plan().matches().get(source).candidates().getFirst().preimage();definition.key().columns().forEach(c->values.put(c,existing.get(c)));
        } else if(decision.action()==DecisionAction.INSERT_NEW) {
            switch(definition.idStrategy().type()) {
                case SEQUENCE -> {
                    var value=new EncodedValue(OracleType.NUMBER,next(definition.idStrategy().sequence()).toPlainString(),null);String column=definition.key().columns().getFirst();
                    try(var ignored=new OracleValueCodec().decode(value,store.table(source).columns().get(column))){}
                    values.put(column,value);
                }
                case COMPOSITE -> { }
                case IDENTITY_OR_TRIGGER -> {
                    if(Collections.disjoint(pending,definition.key().columns()))throw new IllegalArgumentException("Gerçek anahtar üreteci bulunamadı.");
                }
                default -> throw new IllegalArgumentException("Bu anahtar stratejisinin tahsis yolu henüz doğrulanmadı.");
            }
        } else preserve(source,definition);
        var allocation=new AllocationResult(source,values,pending);store.allocate(allocation);return allocation;
    }
    private void preserve(SourceRowId source,TableProfile definition)throws SQLException {
        var strategy=definition.idStrategy();
        for(String name:definition.key().columns()) {
            String expression=store.table(source).columns().get(name).defaultExpression();
            if(expression==null||expression.isBlank()||expression.strip().equalsIgnoreCase("NULL"))continue;
            if(strategy.type()!=IdStrategyType.SEQUENCE)throw new IllegalArgumentException("Anahtar DEFAULT üreteci için doğrulanmış sequence eşlemesi gerekir.");
            String expected=OracleIdentifier.quote(strategy.sequence().owner())+"."+OracleIdentifier.quote(strategy.sequence().name());
            String actual=expression.strip();
            if(!actual.equals(expected+".NEXTVAL")&&!actual.equals(expected+".\"NEXTVAL\""))throw new IllegalArgumentException("Anahtar DEFAULT ifadesi seçilen sequence ile uyuşmuyor.");
        }
        if(strategy.type()==IdStrategyType.SEQUENCE) {
            var baseline=store.plan().preview().target().sequences().get(strategy.sequence());
            var current=new OracleMetadataReader().inspectSequence(session,strategy.sequence()).orElseThrow(()->new IllegalArgumentException("Sequence artık görünmüyor."));
            if(!current.equals(baseline)||current.cacheSize()!=0||current.cycle()||current.scalable()||current.sharded()||current.sessionScoped())throw new IllegalArgumentException("Kaynak anahtarı korumak için değişmemiş NOCACHE ve global sequence gerekir.");
            var anchor=next(strategy.sequence());var value=new java.math.BigDecimal(source.key().values().getFirst().value());var distance=value.subtract(anchor);
            boolean inBounds=value.compareTo(current.minValue())>=0&&value.compareTo(current.maxValue())<=0;
            if(inBounds&&distance.signum()==current.incrementBy().signum()&&distance.remainder(current.incrementBy()).signum()==0)throw new IllegalArgumentException("Korunacak anahtar sequence'in gelecekte üreteceği değerlerle çakışıyor.");
        } else if(strategy.type()!=IdStrategyType.PRESERVE&&strategy.type()!=IdStrategyType.COMPOSITE)throw new IllegalArgumentException("Anahtar üreteci kaynak değerini koruyamaz.");
    }
    private java.math.BigDecimal next(TableId sequence)throws SQLException {
        String sql="SELECT "+OracleIdentifier.quote(sequence.owner())+"."+OracleIdentifier.quote(sequence.name())+".NEXTVAL FROM DUAL";
        try(var query=session.connection().prepareStatement(sql)) {
            query.setQueryTimeout(30);try(var result=query.executeQuery()) {
                if(!result.next())throw new SQLException("Sequence tahsis sonucu eksik.");var value=result.getBigDecimal(1);
                if(value==null||result.next())throw new SQLException("Sequence tahsis sonucu tek dolu değer olmalıdır.");return value;
            }
        }
    }
}
