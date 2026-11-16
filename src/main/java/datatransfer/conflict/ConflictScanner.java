package datatransfer.conflict;

import datatransfer.archive.VerifiedPackage;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.codec.*;
import java.io.IOException;
import java.sql.SQLException;
import java.util.*;

/**
 * Oracle Data Transfer paketini hedefte yazma yapmadan karşılaştırır ve somut çakışma önizlemesi üretir.
 * Paket veya hedef şema değişirse kısmi önizleme döndürmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ConflictScanner {
    /** İncelenmemiş etkin trigger varsa önizlemeyi engeller. */
    public Preview preview(OracleSession target,VerifiedPackage source,Profile profile,MetadataSnapshot metadata)throws SQLException,IOException {
        return preview(target,source,profile,metadata,Set.of());
    }
    /** Açıkça incelenmiş trigger özetleriyle paketin bütün kayıtlarını hedefe karşı değerlendirir. */
    public Preview preview(OracleSession target,VerifiedPackage source,Profile profile,MetadataSnapshot metadata,Set<String> approvedTriggerHashes)throws SQLException,IOException {
        if(!source.manifest().profile().equals(profile))throw new IllegalArgumentException("Önizleme profili imzalı paket profiliyle uyuşmuyor.");
        source.verifyUnchanged();approvedTriggerHashes=Set.copyOf(approvedTriggerHashes);
        if(metadata==null||metadata.side()!=MetadataSide.TARGET||!new OracleCapabilities().check(metadata,profile,approvedTriggerHashes).supported())
            throw new IllegalArgumentException("Önizleme için desteklenen hedef metadata gereklidir.");
        var inspector=new OracleMetadataReader();var hashes=new PreviewHashes();String metadataHash=hashes.metadata(metadata);
        requireMetadata(metadataHash,inspector.inspect(target,profile,MetadataSide.TARGET),hashes);
        var referenceReader=new OracleReferenceReader();var references=referenceReader.inspect(target,metadata.tables().keySet());
        var definitions=new HashMap<TableId,TableProfile>();profile.tables().forEach(t->definitions.put(t.table(),t));
        var matches=new LinkedHashMap<SourceRowId,List<MatchCandidate>>();var differences=new LinkedHashMap<SourceRowId,List<ColumnDiff>>();
        var budget=new PreviewBudget(profile.limits(),SourceDatabaseIdentity.from(metadata.identity()));
        try(var reader=TargetSnapshotReader.open(target)) {
            var batch=new ArrayList<RowEnvelope>();long[] batchBytes={0};var rowCodec=new RowJsonCodec();
            source.forEachRow(row->{
                long size=rowCodec.encode(row,profile.limits().maxRowBytes()).length;
                if(!batch.isEmpty()&&(batch.size()>=64||!batch.getFirst().id().table().equals(row.id().table())||batchBytes[0]+size>4_194_304)) {
                    var definition=definitions.get(batch.getFirst().id().table());
                    scanBatch(reader,batch,definition,metadata.tables().get(definition.target()),source,profile.limits(),budget,matches,differences);
                    batch.clear();batchBytes[0]=0;
                }
                batch.add(row);batchBytes[0]+=size;
            });
            if(!batch.isEmpty()) {
                var definition=definitions.get(batch.getFirst().id().table());
                scanBatch(reader,batch,definition,metadata.tables().get(definition.target()),source,profile.limits(),budget,matches,differences);
            }
            source.verifyUnchanged();requireMetadata(metadataHash,inspector.inspect(target,profile,MetadataSide.TARGET),hashes);
            if(!references.equals(referenceReader.inspect(target,metadata.tables().keySet())))throw new IllegalArgumentException("Hedefe gelen referanslar önizleme sırasında değişti.");
            var resolved=new MatchResolver().resolveAll(matches);var rows=new LinkedHashMap<SourceRowId,RowPreview>();
            resolved.forEach((id,resolution)->rows.put(id,new RowPreview(resolution,differences.get(id))));
            return new Preview(source.sha256(),hashes.profile(profile),metadataHash,metadata,reader.scn(),rows,approvedTriggerHashes,references);
        }
    }
    /** Grubun adaylarını toplam önizleme bütçesine alır ve her kaynak için kolon farklarını hesaplar. */
    private void scanBatch(TargetSnapshotReader reader,List<RowEnvelope> batch,TableProfile definition,TableMetadata table,
        VerifiedPackage source,TransferLimits limits,PreviewBudget budget,Map<SourceRowId,List<MatchCandidate>> matches,
        Map<SourceRowId,List<ColumnDiff>> differences)throws SQLException,IOException {
        var batchMatches=reader.matchBatch(definition,table,batch,source,limits);
        for(var row:batch) {
            var candidates=new ArrayList<MatchCandidate>();
            for(var candidate:batchMatches.get(row.id()))candidates.add(budget.account(candidate));
            matches.put(row.id(),candidates);var seen=new HashSet<TargetRowId>();var changes=new ArrayList<ColumnDiff>();
            for(var candidate:candidates)if(seen.add(candidate.target()))for(var entry:candidate.preimage().entrySet()) {
                boolean generated=definition.columns().stream().anyMatch(c->c.name().equals(entry.getKey())&&c.targetGenerated());
                var incoming=generated?row.values().get(entry.getKey()):reader.normalize(row.values().get(entry.getKey()),table.columns().get(entry.getKey()));
                ColumnDiff.between(candidate.target(),entry.getKey(),incoming,entry.getValue()).ifPresent(changes::add);
            }
            differences.put(row.id(),List.copyOf(changes));
        }
    }
    private void requireMetadata(String expected,MetadataSnapshot actual,PreviewHashes hashes)throws IOException {
        if(!actual.issues().isEmpty()||!expected.equals(hashes.metadata(actual)))throw new IllegalArgumentException("Hedef kimliği veya metadata değişti. Yeni önizleme gereklidir.");
    }
    /**
     * Tekil hedef ön görüntülerini sınırlar ve aynı hedefin değerlerini adaylar arasında paylaşır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class PreviewBudget {
        private final TransferLimits limits;private final SourceDatabaseIdentity identity;
        private final Map<TargetRowId,Map<String,EncodedValue>> images=new HashMap<>();
        private long bytes;
        PreviewBudget(TransferLimits limits,SourceDatabaseIdentity identity){this.limits=limits;this.identity=identity;}
        MatchCandidate account(MatchCandidate candidate)throws IOException {
            var previous=images.get(candidate.target());
            if(previous==null) {
                long size=new RowJsonCodec().encode(new RowEnvelope(1,new SourceRowId(identity,candidate.target().table(),candidate.target().key()),candidate.preimage()),limits.maxRowBytes()).length;
                for(var value:candidate.preimage().values())if(value.lob()!=null)size=Math.addExact(size,value.lob().byteLength());
                if(images.size()>=limits.maxRows()||size>limits.maxUncompressedBytes()-bytes)throw new IOException("Hedef önizlemesi kayıt veya toplam boyut sınırını aşıyor.");
                bytes+=size;images.put(candidate.target(),candidate.preimage());return candidate;
            }
            if(!previous.equals(candidate.preimage()))throw new IllegalArgumentException("Hedef ön görüntüsü aynı önizlemede değişti.");
            return new MatchCandidate(candidate.target(),candidate.rule(),previous);
        }
    }
}
