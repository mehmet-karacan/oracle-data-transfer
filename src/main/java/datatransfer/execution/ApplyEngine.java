package datatransfer.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.archive.VerifiedPackage;
import datatransfer.codec.EncodedValue;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.mapping.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.recovery.*;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.*;

/**
 * Oracle Data Transfer doğrulanmış planını tek SERIALIZABLE transaction içinde uygular ve commit öncesinde doğrular.
 * Yeni ve yalnız bu işe ayrılmış oturum gerektirir. Transaction başlayamazsa çağıranın işini geri almaz.
 * Commit hatasında tekrar deneme veya rollback yapmaz. Oturum, günlük ve yerel kilit çağıran tarafından kapatılır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ApplyEngine {
    private final ObjectMapper json=new ObjectMapper();

    /** Planı kalıcı kararlara bağlar, DML uygular ve bilinen ya da belirsiz sonucu hassas veri olmadan verir. */
    public ApplyResult apply(OracleSession target,ExecutionPlan plan,VerifiedPackage source,RunJournal journal,LocalRunGuard guard) {
        Objects.requireNonNull(target);Objects.requireNonNull(plan);Objects.requireNonNull(source);Objects.requireNonNull(journal);Objects.requireNonNull(guard);
        UUID runId=journal.binding().runId();boolean started=false;
        try {
            journal.binding().requirePlan(plan);guard.requireHeld(journal.binding());plan.requireCurrent(plan.preview(),plan.decisions(),source);
            if(target.connection().getAutoCommit())throw new IllegalArgumentException("Uygulama autocommit kapalı oturum gerektirir.");
            var order=new DependencyOrder().order(plan);new JournalPlanWriter().prepare(journal,plan);
            // Bu oturuma ilk SQL burada gönderilir. Başarısız SET TRANSACTION önceden bulunan işi geri almaz.
            try(var statement=target.connection().prepareStatement("SET TRANSACTION ISOLATION LEVEL SERIALIZABLE")){statement.setQueryTimeout(30);statement.execute();started=true;}
            verifySchema(target,plan);
            var insertTables=new HashSet<TableId>();var definitions=new HashMap<TableId,TableProfile>();plan.profile().tables().forEach(t->definitions.put(t.table(),t));
            for(var entry:plan.rows().entrySet())if(entry.getValue().action()==DecisionAction.INSERT_NEW||entry.getValue().action()==DecisionAction.INSERT_PRESERVE)insertTables.add(definitions.get(entry.getKey().table()).target());
            var storage=new OracleSegmentReadiness().inspect(target,insertTables);if(!storage.valid())throw new PlanValidationException(storage.issues());
            journal.appendDurable(new RunEvent.State(RunState.APPLYING));
            var current=new CurrentTargetReader(target,plan);var verifier=new TargetVerifier(target,plan);
            for(var existing:orderedExisting(plan)) {
                guard.requireHeld(journal.binding());var image=current.lockAndVerify(existing.candidate());
                journal.appendDurable(new RunEvent.BeforeImage(existing.source(),existing.candidate().target(),image));
            }
            var mappings=new KeyMappingStore(plan);var allocator=new KeyAllocator(target,mappings);
            for(var entry:plan.rows().entrySet())if(entry.getValue().action()!=DecisionAction.SKIP_EXCLUDE)
                journal.appendDurable(new RunEvent.Allocation(allocator.allocate(entry.getKey())));
            var rewriter=new ReferenceRewriter();var conflicts=new MappedConflictChecker(target,mappings);
            var after=new ArrayList<Postimage>();
            for(var id:order.reused()) {
                var row=rewriter.rewrite(source.readRow(id),mappings);conflicts.requireNoConflicts(row);
                var values=verifier.verify(row);var mapping=row.mapping(plan.packageId(),MappingState.REUSED);mappings.record(mapping);
                journal.appendDurable(new RunEvent.RowResult(mapping,values));after.add(new Postimage(mapping.target(),Set.copyOf(values.keySet()),fingerprint(values)));
            }
            var constraints=new ConstraintDeferral(target,order);constraints.defer();
            var insert=new OracleInsertWriter(target);OracleUpdateWriter update=null;
            for(var group:order.groups())for(var id:group.rows()) {
                guard.requireHeld(journal.binding());var row=rewriter.rewrite(source.readRow(id),mappings);TargetRow written;
                if(row.action()==DecisionAction.UPDATE) {
                    if(update==null)update=new OracleUpdateWriter(target,plan);written=update.update(row,mappings,source);
                }else written=insert.insert(row,mappings,source);
                var values=verifier.verify(written);var mapping=mappings.require(id);
                journal.appendDurable(new RunEvent.RowResult(mapping,values));after.add(new Postimage(mapping.target(),Set.copyOf(values.keySet()),fingerprint(values)));
            }
            // Tam satırları bellekte biriktirmek yerine gerçek anahtar ve tipli son görüntü özeti tutulur.
            for(var expected:after) {
                var actual=current.read(expected.target(),false,expected.columns()).orElseThrow(()->new IllegalArgumentException("Son doğrulamada hedef kaydı bulunamadı."));
                if(!expected.hash().equals(fingerprint(actual)))throw new IllegalArgumentException("Son doğrulamada hedef değerleri değişti.");
            }
            constraints.validate();verifySchema(target,plan);source.verifyUnchanged();guard.requireHeld(journal.binding());
            journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));guard.requireHeld(journal.binding());
        }catch(IOException|SQLException|RuntimeException error) {
            if(!started)return new ApplyResult(runId,ApplyOutcome.NOT_STARTED,false,code(error));
            try {target.connection().rollback();}
            catch(SQLException|RuntimeException rollbackError){return new ApplyResult(runId,ApplyOutcome.ROLLBACK_UNKNOWN,false,"ROLLBACK_UNCONFIRMED");}
            boolean recorded=record(journal,RunState.ROLLED_BACK);return new ApplyResult(runId,ApplyOutcome.ROLLED_BACK,recorded,code(error));
        }
        try {target.connection().commit();}
        catch(SQLException|RuntimeException error) {
            boolean recorded=record(journal,RunState.COMMIT_UNKNOWN);return new ApplyResult(runId,ApplyOutcome.COMMIT_UNKNOWN,recorded,"COMMIT_UNCONFIRMED");
        }
        boolean recorded=record(journal,RunState.COMMITTED);
        return new ApplyResult(runId,ApplyOutcome.COMMITTED,recorded,recorded?"NONE":"JOURNAL_TERMINAL_FAILED");
    }
    private void verifySchema(OracleSession target,ExecutionPlan plan)throws IOException,SQLException {
        var metadata=new OracleMetadataReader().inspect(target,plan.profile(),MetadataSide.TARGET);
        if(!new PreviewHashes().metadata(metadata).equals(plan.preview().metadataHash()))throw new IllegalArgumentException("Hedef kimliği veya metadata değişti.");
        var references=new OracleReferenceReader().inspect(target,metadata.tables().keySet());
        if(!references.equals(plan.preview().references()))throw new IllegalArgumentException("Hedefe gelen referanslar değişti.");
    }
    private List<Existing> orderedExisting(ExecutionPlan plan)throws IOException {
        var result=new ArrayList<Existing>();
        for(var entry:plan.rows().entrySet())if(entry.getValue().action()==DecisionAction.UPDATE||entry.getValue().action()==DecisionAction.SKIP_REUSE) {
            var candidate=plan.matches().get(entry.getKey()).candidates().getFirst();
            result.add(new Existing(entry.getKey(),candidate,json.writeValueAsString(candidate.target().key())));
        }
        result.sort(Comparator.comparing((Existing e)->e.candidate().target().table().owner()).thenComparing(e->e.candidate().target().table().name()).thenComparing(Existing::sortKey));
        return result;
    }
    private String fingerprint(Map<String,EncodedValue> values)throws IOException {
        try {
            var digest=MessageDigest.getInstance("SHA-256");try(var output=new DigestOutputStream(OutputStream.nullOutputStream(),digest)){json.writeValue(output,new TreeMap<>(values));}
            return HexFormat.of().formatHex(digest.digest());
        }catch(NoSuchAlgorithmException error){throw new IllegalStateException("SHA-256 kullanılamıyor.");}
    }
    private boolean record(RunJournal journal,RunState state) {
        try{journal.appendDurable(new RunEvent.State(state));return true;}catch(IOException|RuntimeException error){return false;}
    }
    private String code(Exception error) {
        if(error instanceof SQLException sql)return "ORACLE_"+sql.getErrorCode();
        if(error instanceof IOException)return "IO_FAILED";
        if(error instanceof PlanValidationException validation&&!validation.issues().isEmpty())return validation.issues().getFirst().code();
        return "VALIDATION_FAILED";
    }
    /**
     * Son kontrol için tam payload yerine gerçek hedef anahtarını ve içerik özetini tutar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Postimage(TargetRowId target,Set<String> columns,String hash){}
    /**
     * Mevcut kayıt kilitlerini her çalışmada aynı tablo ve anahtar sırasıyla almaya yarar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Existing(SourceRowId source,MatchCandidate candidate,String sortKey){}
}
