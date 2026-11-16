package datatransfer.model;

import java.util.*;

/**
 * Oracle Data Transfer trigger inceleme kimliğini ve yazdığı bilinen kolonları saklar.
 * bodyHash gövdeyi, tam kaynak tanımını ve tablo bağını kapsar. Açık kod bu kayda eklenmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record TriggerMetadata(String owner, String name, String type, String event, boolean enabled, boolean bodyVisible,
    String bodyHash, Set<String> writtenColumns) {
    public TriggerMetadata { writtenColumns = Set.copyOf(writtenColumns); }
}
