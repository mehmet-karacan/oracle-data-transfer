package datatransfer.model;

import java.util.List;

/**
 * Oracle Data Transfer için sürümlü tablo seçimi ve aktarım kurallarını bir araya getirir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record Profile(int profileVersion, String name, List<TableProfile> tables, List<RootSelection> roots, List<Relation> relations, TransferLimits limits) {
    public Profile {
        tables = tables == null ? List.of() : List.copyOf(tables);
        roots = roots == null ? List.of() : List.copyOf(roots);
        relations = relations == null ? List.of() : List.copyOf(relations);
        limits = limits == null ? TransferLimits.defaults() : limits;
    }
}

