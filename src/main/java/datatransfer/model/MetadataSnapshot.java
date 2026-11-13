package datatransfer.model;

import java.util.*;

/**
 * Aynı Oracle oturumundan okunan profil metadata bilgilerini ve çözülemeyen nesneleri kaydeder.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record MetadataSnapshot(TargetIdentity identity, MetadataSide side, Map<TableId,TableMetadata> tables,
    Map<TableId,SequenceMetadata> sequences, List<datatransfer.profile.ValidationIssue> issues, java.time.Instant inspectedAt) {
    public MetadataSnapshot { tables = Map.copyOf(tables); sequences = Map.copyOf(sequences); issues = List.copyOf(issues); }
}
