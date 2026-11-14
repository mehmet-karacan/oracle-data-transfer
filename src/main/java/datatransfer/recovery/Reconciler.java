package datatransfer.recovery;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.decision.DecisionAction;
import datatransfer.model.*;
import datatransfer.oracle.*;
import java.io.*;
import java.sql.SQLException;
import java.util.*;

/**
 * Oracle Data Transfer kalıcı eşlemelerini ve görüntü özetlerini hedefte tek SCN ile salt okunur karşılaştırır.
 * Commit geçmişi çıkarmaz. Kayıt, metadata veya okuma kanıtı eksikse belirsiz rapor verir. Oturumu kapatmaz ve transaction değiştirmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class Reconciler {
    /** Hedef kimliğini ve her gerçek anahtarın ön/son görüntüsünü denetler. SQL, anahtar veya veri değerleri rapor metnine alınmaz. */
    public ReconciliationReport inspect(OracleSession target,RecoverableRun run) {
        Objects.requireNonNull(target);Objects.requireNonNull(run);long scn=0;
        var rows=new LinkedHashMap<SourceRowId,ReconciliationReport.RowObservation>();var metadata=new OracleMetadataReader();
        try {
            if(!metadata.identity(target).equals(run.binding().target()))return ambiguous(run,scn,rows,"TARGET_IDENTITY_CHANGED");
            if(run.decisions().size()!=run.binding().rowCount())return ambiguous(run,scn,rows,"MISSING_DECISIONS");
            try(var snapshot=OracleSnapshotReader.open(target)) {
                scn=snapshot.scn();var reader=new ImageReader(target,snapshot);boolean before=true,after=true;
                for(var entry:run.decisions().entrySet()) {
                    var source=entry.getKey();var decision=entry.getValue();
                    if(decision.action()==DecisionAction.SKIP_EXCLUDE){rows.put(source,new ReconciliationReport.RowObservation(true,true,"EXCLUDED"));continue;}
                    var mapping=run.mappings().get(source);var old=run.beforeImages().get(source);var expected=run.afterImages().get(source);
                    if(mapping==null||expected==null){rows.put(source,new ReconciliationReport.RowObservation(false,false,"MISSING_RESULT"));before=false;after=false;continue;}
                    boolean insertion=decision.action()==DecisionAction.INSERT_NEW||decision.action()==DecisionAction.INSERT_PRESERVE;
                    if(!insertion&&old==null){rows.put(source,new ReconciliationReport.RowObservation(false,false,"MISSING_PREIMAGE"));before=false;after=false;continue;}
                    try {
                        var current=reader.read(mapping.target(),expected.columns().keySet());
                        boolean wasBefore=insertion?current.isEmpty():current.isPresent()&&old.matches(current.get());
                        boolean wasAfter=current.isPresent()&&expected.matches(current.get());
                        String reason=wasBefore&&wasAfter?"INDISTINGUISHABLE":wasBefore?"MATCHES_BEFORE":wasAfter?"MATCHES_AFTER":"DIFFERENT_OR_MISSING";
                        rows.put(source,new ReconciliationReport.RowObservation(wasBefore,wasAfter,reason));before&=wasBefore;after&=wasAfter;
                    }catch(IOException|SQLException|IllegalArgumentException error){rows.put(source,new ReconciliationReport.RowObservation(false,false,"READ_OR_SCHEMA_UNCONFIRMED"));before=false;after=false;}
                }
                if(!reader.unchanged()||!metadata.identity(target).equals(run.binding().target()))return ambiguous(run,scn,rows,"TARGET_SCHEMA_CHANGED");
                if(before==after)return ambiguous(run,scn,rows,before?"NO_DISTINGUISHING_CHANGE":"MIXED_OR_UNCONFIRMED");
                return new ReconciliationReport(run.binding().runId(),run.state(),before?ReconciliationReport.Observation.OBSERVED_BEFORE:ReconciliationReport.Observation.OBSERVED_AFTER,scn,rows,"OBSERVATION_ONLY");
            }
        }catch(SQLException|IllegalArgumentException error){return ambiguous(run,scn,rows,"READ_OR_SCHEMA_UNCONFIRMED");}
    }
    private ReconciliationReport ambiguous(RecoverableRun run,long scn,Map<SourceRowId,ReconciliationReport.RowObservation> rows,String reason) {
        return new ReconciliationReport(run.binding().runId(),run.state(),ReconciliationReport.Observation.AMBIGUOUS,scn,rows,reason);
    }
    /**
     * Hedef satırlarını aynı SCN üzerinden boyut sınırıyla okur ve okunan tabloların metadata değişimini denetler.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class ImageReader {
        private final OracleSession session;private final OracleSnapshotReader snapshot;
        private final Map<TableId,TableMetadata> tables=new LinkedHashMap<>();
        private final OracleMetadataReader metadata=new OracleMetadataReader();private final OracleValueCodec codec=new OracleValueCodec();
        private final ObjectMapper json=new ObjectMapper();private final TransferLimits limits=TransferLimits.defaults();private long bytes;
        ImageReader(OracleSession session,OracleSnapshotReader snapshot){this.session=session;this.snapshot=snapshot;}
        Optional<Map<String,EncodedValue>> read(TargetRowId target,Set<String> selected)throws IOException,SQLException {
            var table=tables.get(target.table());if(table==null){table=metadata.inspectTable(session,target.table()).orElseThrow(()->new IllegalArgumentException("Hedef tablo görünmüyor."));tables.put(target.table(),table);}
            if(table.temporary()||!table.selectable()||!table.policiesVisible()||!table.enabledPolicies().isEmpty()||!table.columns().keySet().containsAll(selected))throw new IllegalArgumentException("Hedef görüntüsünün metadata kapsamı doğrulanamadı.");
            var key=target.key();var currentTable=table;
            if(!selected.containsAll(key.columns())||table.constraints().stream().noneMatch(c->Set.of("P","U").contains(c.type())&&c.enabled()&&c.validated()&&c.columns().equals(key.columns())&&c.columns().stream().allMatch(n->!currentTable.columns().get(n).nullable())))throw new IllegalArgumentException("Hedef kayıt anahtarı doğrulanamadı.");
            var filters=new ArrayList<FilterPredicate>();for(int i=0;i<key.columns().size();i++)filters.add(new FilterPredicate(key.columns().get(i),FilterOperator.EQ,List.of(key.values().get(i))));
            var names=selected.stream().sorted().toList();var found=new ArrayList<Map<String,EncodedValue>>();
            snapshot.read(table,names,filters,2,row->{
                try {
                    var values=new LinkedHashMap<String,EncodedValue>();long scalar=0;int position=1;
                    for(String name:names) {
                        var value=codec.encode(row,position++,currentTable.columns().get(name),type->new FingerprintLob(),limits.maxLobBytes());
                        long size=json.writeValueAsBytes(name).length+json.writeValueAsBytes(value).length+2;scalar=Math.addExact(scalar,size);bytes=Math.addExact(bytes,size);
                        if(value.lob()!=null)bytes=Math.addExact(bytes,value.lob().byteLength());
                        if(scalar>limits.maxRowBytes()||bytes>limits.maxUncompressedBytes())throw new IOException("Kurtarma görüntüsü okuma sınırı aşıldı.");values.put(name,value);
                    }
                    found.add(Map.copyOf(values));
                }catch(IOException error){throw new SQLException("Kurtarma görüntüsü kodlanamadı.");}
            });
            if(found.size()>1)throw new IllegalArgumentException("Hedef anahtarı tek kayıt döndürmedi.");return found.isEmpty()?Optional.empty():Optional.of(found.getFirst());
        }
        boolean unchanged()throws SQLException {
            for(var table:tables.values())if(!metadata.inspectTable(session,table.table()).filter(table::equals).isPresent())return false;return true;
        }
    }
    /**
     * Hedef LOB değerinin içeriğini kaydetmeden kodlayıcının uzunluk ve özet hesaplamasını sağlar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class FingerprintLob implements LobWrite {
        @Override public OutputStream output(){return OutputStream.nullOutputStream();}
        @Override public String finish(){return "recovery-fingerprint";}
        @Override public void close(){}
    }
}
