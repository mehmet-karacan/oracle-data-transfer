package datatransfer.archive;

import datatransfer.model.*;
import java.util.*;

/**
 * Oracle Data Transfer paketinin profilini, kaynak şemasını, SCN değerini ve parça üyeliğini imzaya bağlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record PackageManifest(int formatVersion,UUID packageId,Profile profile,TargetIdentity source,long sourceScn,
    List<TableMetadata> tables,List<SequenceMetadata> sequences,List<ChunkDescriptor> chunks,List<TableCount> tableCounts,long rowCount,long payloadBytes) {
    public PackageManifest {tables=List.copyOf(tables);sequences=List.copyOf(sequences);chunks=List.copyOf(chunks);tableCounts=List.copyOf(tableCounts);}
    /** Kaydedilmiş kaynak metadata bilgisini oluşturur. Hedefin canlı doğrulamasının yerine geçmez. */
    public MetadataSnapshot sourceMetadata() {
        var tableMap=new LinkedHashMap<TableId,TableMetadata>();tables.forEach(table->tableMap.put(table.table(),table));
        var sequenceMap=new LinkedHashMap<TableId,SequenceMetadata>();sequences.forEach(sequence->sequenceMap.put(sequence.sequence(),sequence));
        return new MetadataSnapshot(source,MetadataSide.SOURCE,tableMap,sequenceMap,List.of(),java.time.Instant.EPOCH);
    }
}
