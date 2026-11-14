package datatransfer.sqlclient;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.execution.*;
import datatransfer.mapping.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.recovery.*;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.*;

/**
 * Oracle Data Transfer sabit SQL planını tek istemci oturumunda ve kalıcı günlük denetiminde uygular.
 * Metadata için ayrı kendi JDBC oturumunu açar. İş verisini ve commit edilmemiş görüntüleri yalnız SQL oturumunda işler.
 * Commit yanıtı belirsizse tekrar commit veya rollback göndermez. Çağıranın günlüğünü ve yerel kilidini kapatmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class SqlClientRunner {
    private final ConnectionProfile profile;
    private final CredentialProvider credentials;
    private final SqlClientConnection.Factory connections;
    /** Bağlantı sırlarını dosyaya veya çıktıya taşımayan operatör bağımlılıklarını alır. */
    public SqlClientRunner(ConnectionProfile profile,CredentialProvider credentials,Path workspace,Duration timeout) {
        this(profile,credentials,workspace,timeout,client->SqlClientChannel.open(client,profile,credentials,workspace,timeout));
    }
    SqlClientRunner(ConnectionProfile profile,CredentialProvider credentials,Path workspace,Duration timeout,SqlClientConnection.Factory connections) {
        this.profile=Objects.requireNonNull(profile);this.credentials=Objects.requireNonNull(credentials);Objects.requireNonNull(workspace);Objects.requireNonNull(timeout);this.connections=Objects.requireNonNull(connections);
        if(timeout.isNegative()||timeout.isZero()||timeout.compareTo(Duration.ofMinutes(5))>0)throw new IllegalArgumentException("SQL yanıt süresi geçersiz.");
    }
    /** Ön görüntüler ve eşlemeler kalıcı olduktan sonra yazar. Bilinen sonucu günlüğün son olayından ayrı bildirir. */
    public ApplyResult run(ClientExecutable client,ScriptArtifact artifact,RunJournal journal,LocalRunGuard guard) {
        Objects.requireNonNull(client);Objects.requireNonNull(artifact);Objects.requireNonNull(journal);Objects.requireNonNull(guard);
        UUID runId=journal.binding().runId();var plan=artifact.plan();boolean started=false;
        SqlClientConnection channel=null;OracleSession metadata=null;
        try {
            try {
                journal.binding().requirePlan(plan);guard.requireHeld(journal.binding());artifact.verifyUnchanged();
                new JournalPlanWriter().prepare(journal,plan);
                metadata=new OracleConnector(credentials).open(profile);verifySchema(metadata,plan);
                var storage=new OracleSegmentReadiness().inspect(metadata,insertTables(plan));if(!storage.valid())throw new PlanValidationException(storage.issues());
                channel=connections.open(client);
                exchange(channel,"SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;\n");started=true;
                identity(channel,plan);journal.appendDurable(new RunEvent.State(RunState.APPLYING));
                for(var id:artifact.preflightOrder()) {
                    guard.requireHeld(journal.binding());var step=artifact.preflight(id);var image=step.newImage();channel.read(step.sql(),step.marker(),image);
                    var actual=step.verify(image.values());journal.appendDurable(new RunEvent.BeforeImage(id,new TargetRowId(actual.table(),actual.key()),actual.values()));
                }
                for(var id:artifact.operations())journal.appendDurable(new RunEvent.Allocation(artifact.mappings().allocation(id).orElseThrow()));
                for(var id:artifact.operations()) {
                    guard.requireHeld(journal.binding());var row=artifact.expected(id);
                    journal.appendDurable(new RunEvent.FixedMapping(new KeyMapping(plan.packageId(),id,new TargetRowId(row.table(),row.key()),row.action(),MappingState.ALLOCATED,row.referenceValues())));
                }
                // Bütün bilinen çakışmalar ilk iş DML'inden önce aynı SQL transaction görüntüsünde aranır.
                for(var id:artifact.operations()){guard.requireHeld(journal.binding());exchange(channel,artifact.checkKeys(artifact.expected(id)));}
                var checks=new ArrayList<SqlPostimage>();long actualBytes=0;var json=new ObjectMapper();
                for(var id:artifact.operations()) {
                    guard.requireHeld(journal.binding());var step=artifact.operation(id);var image=step.newImage();channel.read(step.sql(),step.marker(),image);
                    var values=image.values();var actual=step.verify(values);actualBytes+=json.writeValueAsBytes(values).length;
                    if(actualBytes>plan.profile().limits().maxUncompressedBytes())throw new IllegalArgumentException("SQL son görüntü toplam boyutu sınırı aşıldı.");
                    var mapping=actual.mapping(plan.packageId(),actual.action()==DecisionAction.SKIP_REUSE?MappingState.REUSED:MappingState.WRITTEN);
                    journal.appendDurable(new RunEvent.RowResult(mapping,values));checks.add(step.checkpoint(values));
                }
                for(var check:checks){guard.requireHeld(journal.binding());var image=check.newImage();channel.read(check.sql(),check.marker(),image);check.verify(image.values());}
                exchange(channel,"SET CONSTRAINTS ALL IMMEDIATE;\n");identity(channel,plan);verifySchema(metadata,plan);artifact.verifyUnchanged();guard.requireHeld(journal.binding());
                exchange(channel,"");journal.appendDurable(new RunEvent.State(RunState.READY_TO_COMMIT));guard.requireHeld(journal.binding());
            }catch(IOException|SQLException|RuntimeException failure) {
                if(!started)return new ApplyResult(runId,ApplyOutcome.NOT_STARTED,false,code(failure));
                try {exchange(channel,"ROLLBACK;\n");}
                catch(IOException|RuntimeException rollbackFailure){return new ApplyResult(runId,ApplyOutcome.ROLLBACK_UNKNOWN,false,"ROLLBACK_UNCONFIRMED");}
                return new ApplyResult(runId,ApplyOutcome.ROLLED_BACK,record(journal,RunState.ROLLED_BACK),code(failure));
            }
            try {exchange(channel,"COMMIT;\n");}
            catch(IOException|RuntimeException failure){return new ApplyResult(runId,ApplyOutcome.COMMIT_UNKNOWN,record(journal,RunState.COMMIT_UNKNOWN),"COMMIT_UNCONFIRMED");}
            boolean recorded=record(journal,RunState.COMMITTED);
            return new ApplyResult(runId,ApplyOutcome.COMMITTED,recorded,recorded?"NONE":"JOURNAL_TERMINAL_FAILED");
        }finally {
            // Kapatma hatası bilinen commit veya rollback sonucunu değiştirmez.
            if(channel!=null)try{channel.close();}catch(RuntimeException ignored){}
            if(metadata!=null)try{metadata.close();}catch(SQLException|RuntimeException ignored){}
        }
    }
    private void verifySchema(OracleSession session,ExecutionPlan plan)throws IOException,SQLException {
        var metadata=new OracleMetadataReader().inspect(session,plan.profile(),MetadataSide.TARGET);var capabilities=new SqlClientCapabilities().check(plan,metadata);
        if(!capabilities.supported())throw new PlanValidationException(capabilities.issues());
        if(!new OracleReferenceReader().inspect(session,metadata.tables().keySet()).equals(plan.preview().references()))throw new IllegalArgumentException("SQL hedef referansları değişti.");
    }
    private Set<TableId> insertTables(ExecutionPlan plan) {
        var definitions=new HashMap<TableId,TableId>();plan.profile().tables().forEach(t->definitions.put(t.table(),t.target()));var tables=new HashSet<TableId>();
        plan.rows().forEach((id,decision)->{if(decision.action()==DecisionAction.INSERT_NEW||decision.action()==DecisionAction.INSERT_PRESERVE)tables.add(definitions.get(id.table()));});return tables;
    }
    private void identity(SqlClientConnection channel,ExecutionPlan plan)throws IOException {String marker=marker();channel.exchange(SqlTargetIdentity.render(plan.preview().target().identity(),marker),marker);}
    private void exchange(SqlClientConnection channel,String sql)throws IOException {String marker=marker();channel.exchange(sql+"SELECT '"+marker+"' FROM DUAL;\n",marker);}
    private String marker(){return "ODT_"+UUID.randomUUID().toString().replace("-","");}
    private boolean record(RunJournal journal,RunState state){try{journal.appendDurable(new RunEvent.State(state));return true;}catch(IOException|RuntimeException failure){return false;}}
    private String code(Exception failure) {
        if(failure instanceof PlanValidationException validation&&!validation.issues().isEmpty())return validation.issues().getFirst().code();
        if(failure instanceof SQLException sql)return "ORACLE_"+sql.getErrorCode();
        return failure instanceof IOException?"IO_FAILED":"VALIDATION_FAILED";
    }
}
