package datatransfer.execution;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.archive.VerifiedPackage;
import datatransfer.codec.*;
import datatransfer.decision.*;
import datatransfer.mapping.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;

/**
 * Oracle Data Transfer kararındaki seçilmiş kolonları kilitli ve doğrulanmış tek hedef kayıtta günceller.
 * Yazım sonrası bütün seçilmiş değerleri kontrol eder. Hata halinde transaction geri alma sorumluluğu çağırandadır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleUpdateWriter {
    private final OracleSession session;
    private final ExecutionPlan plan;
    private final CurrentTargetReader reader;
    private final TargetVerifier verifier;
    private final ReferenceRewriter rewriter=new ReferenceRewriter();
    private KeyMappingStore activeStore;
    private MappedConflictChecker conflicts;
    /** Tek oturum ve plan için güncelleme yazıcısı oluşturur. Commit veya kapatma yetkisini devralmaz. */
    public OracleUpdateWriter(OracleSession session,ExecutionPlan plan)throws SQLException,IOException {
        this.session=Objects.requireNonNull(session);this.plan=Objects.requireNonNull(plan);reader=new CurrentTargetReader(session,plan);verifier=new TargetVerifier(session,plan);
    }
    /** İmzalı paket ve karar dışındaki değerleri reddeder. Geçici LOB kaynaklarını başarıda ve hatada kapatır. */
    public TargetRow update(TargetRow row,KeyMappingStore mappings,VerifiedPackage source)throws SQLException,IOException {
        mappings.requirePlan(plan);var decision=plan.rows().get(row.source());
        if(decision==null||decision.action()!=DecisionAction.UPDATE||row.action()!=DecisionAction.UPDATE||!row.writeColumns().equals(decision.updateColumns())||!row.pendingColumns().isEmpty())throw new IllegalArgumentException("Güncelleme eylemi veya kolonları planla uyuşmuyor.");
        if(mappings.mapping(row.source()).filter(m->m.state()!=MappingState.ALLOCATED).isPresent())throw new IllegalStateException("Bu hedef kaydı daha önce işlendi.");
        var generated=OracleUpdatePolicy.columns(plan.profile(),plan.preview().target(),row.source().table());
        if(!source.manifest().packageId().equals(plan.packageId())||!source.sha256().equals(plan.decisions().packageHash())||!source.manifest().profile().equals(plan.profile()))throw new IllegalArgumentException("Güncelleme paketi planla uyuşmuyor.");
        var expected=rewriter.rewrite(source.readRow(row.source()),mappings);
        if(!expected.equals(row))throw new IllegalArgumentException("Güncelleme değerleri doğrulanmış paket veya eşlemelerden farklı.");
        var candidate=plan.matches().get(row.source()).candidates().getFirst();reader.lockAndVerify(candidate);
        if(activeStore!=mappings){conflicts=new MappedConflictChecker(session,mappings);activeStore=mappings;}conflicts.requireNoConflicts(row);
        var table=plan.preview().target().tables().get(row.table());var writes=row.writeColumns().stream().sorted().toList();var keys=candidate.target().key();
        String sql="UPDATE "+OracleIdentifier.quote(row.table().owner())+"."+OracleIdentifier.quote(row.table().name())+" SET "+String.join(",",writes.stream().map(c->OracleIdentifier.quote(c)+" = ?").toList())
            +" WHERE "+String.join(" AND ",keys.columns().stream().map(c->OracleIdentifier.quote(c)+" = ?").toList());
        try(var statement=session.connection().prepareStatement(sql);var binds=new BindResources()) {
            statement.setQueryTimeout(30);var codec=new OracleValueCodec();int position=1;
            for(String name:writes){var bind=codec.decode(row.values().get(name),table.columns().get(name),session.connection(),source,plan.profile().limits().maxLobBytes());binds.values.add(bind);bind.bind(statement,position++);}
            for(int i=0;i<keys.columns().size();i++){var value=keys.values().get(i);var bind=codec.decode(new EncodedValue(value.type(),value.value(),null),table.columns().get(keys.columns().get(i)));binds.values.add(bind);bind.bind(statement,position++);}
            if(statement.executeUpdate()!=1)throw new SQLException("UPDATE beklenen tek kaydı değiştirmedi.");
            var actual=verifier.verifyUpdate(row,generated);var references=new LinkedHashMap<String,EncodedValue>();row.referenceValues().keySet().forEach(c->references.put(c,actual.get(c)));
            var key=new KeyTuple(keys.columns(),keys.columns().stream().map(c->{var value=actual.get(c);return new OracleValue(value.type(),value.value());}).toList());
            var written=new TargetRow(row.source(),row.table(),row.action(),actual,row.writeColumns(),Set.of(),key,references);
            mappings.record(written.mapping(plan.packageId(),MappingState.WRITTEN));return written;
        } catch(SQLException error){throw new SQLException("Kayıt güncellenemedi. Oracle kodu: "+error.getErrorCode(),error.getSQLState(),error.getErrorCode());}
    }
    /**
     * Bir locator kapanışı hata verse bile kalan bütün UPDATE bind kaynaklarını serbest bırakır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class BindResources implements AutoCloseable {
        final List<BindValue> values=new ArrayList<>();
        @Override public void close()throws SQLException {
            SQLException failure=null;for(int i=values.size()-1;i>=0;i--)try{values.get(i).close();}catch(SQLException error){if(failure==null)failure=error;else failure.addSuppressed(error);}if(failure!=null)throw failure;
        }
    }
}
