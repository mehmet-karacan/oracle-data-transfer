package datatransfer.model;

import java.util.*;

/**
 * Trigger gövdesini rapora taşımadan inceleme kimliğini ve yazdığı bilinen kolonları saklar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record TriggerMetadata(String owner, String name, String type, String event, boolean enabled, boolean bodyVisible,
    String bodyHash, Set<String> writtenColumns) {
    public TriggerMetadata { writtenColumns = Set.copyOf(writtenColumns); }
}
