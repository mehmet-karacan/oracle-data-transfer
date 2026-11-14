package datatransfer.profile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import datatransfer.model.*;

/**
 * Profildeki seçim, ilişki ve anahtar koruma kurallarını statik olarak denetler.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ProfileValidator {
    /** Profil beyanlarını kontrol eder. Canlı Oracle metadata doğrulaması yapmaz. */
    public ValidationResult validate(Profile profile) {
        var issues = new ArrayList<ValidationIssue>();
        if (profile == null) {
            add(issues, "REQUIRED_PROFILE", "$", "Profil gereklidir.");
            return new ValidationResult(issues);
        }
        if (profile.profileVersion() != 1) add(issues, "UNSUPPORTED_VERSION", "$.profileVersion", "Profil sürümü desteklenmiyor.");
        if (profile.name() == null || !profile.name().matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}")) {
            add(issues, "INVALID_NAME", "$.name", "Profil adı geçersizdir.");
        }
        if (profile.tables().isEmpty()) add(issues, "MISSING_TABLE", "$.tables", "En az bir tablo gereklidir.");
        if (profile.roots().isEmpty()) add(issues, "MISSING_ROOT", "$.roots", "En az bir başlangıç seçimi gereklidir.");
        var tables = new HashMap<TableId, TableProfile>();
        var protectedColumns = new HashMap<TableId, Set<String>>();
        for (int i = 0; i < profile.tables().size(); i++) {
            var table = profile.tables().get(i);
            String path = "$.tables[" + i + "]";
            if (tables.putIfAbsent(table.table(), table) != null) add(issues, "DUPLICATE_TABLE", path, "Tablo birden fazla tanımlanmış.");
            checkTable(table, path, issues);
            var protectedSet = protectedColumns.computeIfAbsent(table.table(), ignored -> new HashSet<>());
            if (table.key() != null) protectedSet.addAll(table.key().columns());
            protectedSet.addAll(table.matchColumns());
            table.columns().stream().filter(ColumnRule::unique).map(ColumnRule::name).forEach(protectedSet::add);
        }
        var relations = new HashMap<String, Relation>();
        for (int i = 0; i < profile.relations().size(); i++) {
            var relation = profile.relations().get(i);
            String path = "$.relations[" + i + "]";
            if (relation.name() == null || !relation.name().matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}")) {
                add(issues, "INVALID_NAME", path + ".name", "İlişki adı geçersizdir.");
            }
            if (relations.putIfAbsent(relation.name(), relation) != null) add(issues, "DUPLICATE_RELATION", path, "İlişki adı birden fazla tanımlanmış.");
            if (relation.direction() == null) add(issues, "MISSING_DIRECTION", path, "İlişki yönü gereklidir.");
            if (relation.fromColumns().isEmpty() || relation.fromColumns().size() != relation.toColumns().size()) {
                add(issues, "RELATION_ARITY", path, "İlişki kolonları bire bir eşleşmelidir.");
            }
            checkColumnReferences(tables.get(relation.from()), relation.fromColumns(), path + ".fromColumns", issues);
            checkColumnReferences(tables.get(relation.to()), relation.toColumns(), path + ".toColumns", issues);
            protectedColumns.computeIfAbsent(relation.from(), ignored -> new HashSet<>()).addAll(relation.fromColumns());
            protectedColumns.computeIfAbsent(relation.to(), ignored -> new HashSet<>()).addAll(relation.toColumns());
            checkRelationTypes(relation, tables, path, issues);
        }
        for (int i = 0; i < profile.tables().size(); i++) {
            var table = profile.tables().get(i);
            for (int j = 0; j < table.columns().size(); j++) {
                var column = table.columns().get(j);
                if (protectedColumns.get(table.table()).contains(column.name()) && (!column.included() || column.masked())) {
                    add(issues, "PROTECTED_COLUMN", "$.tables[" + i + "].columns[" + j + "]", "Anahtar ve ilişki kolonu maskelenemez veya dışlanamaz.");
                }
            }
        }
        for (int i = 0; i < profile.roots().size(); i++) checkRoot(profile.roots().get(i), i, tables, relations, issues);
        checkLimits(profile.limits(), issues);
        return new ValidationResult(issues);
    }

    private void checkTable(TableProfile table, String path, List<ValidationIssue> issues) {
        if (!validId(table.table()) || !validId(table.target())) add(issues, "INVALID_IDENTIFIER", path, "Tablo tanımı geçersizdir.");
        var columns = columnMap(table);
        if (columns.size() != table.columns().size()) add(issues, "DUPLICATE_COLUMN", path + ".columns", "Kolon adı yineleniyor.");
        if (columns.isEmpty()) add(issues, "MISSING_COLUMN", path + ".columns", "Kolon tanımı gereklidir.");
        for (var column : table.columns()) {
            if (!validIdentifier(column.name()) || column.type() == null) add(issues, "INVALID_COLUMN", path + ".columns", "Kolon adı ve tipi gereklidir.");
            if (!column.masked() && column.maskValue()!=null) add(issues,"MASK_WITHOUT_POLICY",path+".columns","Maskeleme etkin değilken sabit maske değeri verilemez.");
            if((column.targetGenerated()||column.targetGeneratedOnUpdate())&&(!column.included()||column.masked()||isLob(column.type())))add(issues,"INVALID_GENERATED_COLUMN",path+".columns","Hedefte üretilecek kolon dahil edilmiş, maskesiz ve skaler olmalıdır.");
            if (column.masked()) {
                if(!column.included())add(issues,"MASK_EXCLUDED_COLUMN",path+".columns","Dışlanan kolona maskeleme uygulanamaz.");
                if(column.maskValue()!=null&&column.maskValue().type()!=column.type())add(issues,"MASK_TYPE",path+".columns","Maske tipi kolonla aynı olmalıdır.");
                if(!column.nullable()&&(column.maskValue()==null||column.maskValue().value()==null))add(issues,"MASK_NULL_REQUIRED",path+".columns","Zorunlu kolona NULL maske verilemez.");
            }
        }
        if (table.key() == null || table.key().kind() == null || table.key().columns().isEmpty()) {
            add(issues, "MISSING_STABLE_KEY", path + ".key", "Kayıt için güvenilir anahtar gereklidir.");
        } else {
            checkColumnReferences(table, table.key().columns(), path + ".key.columns", issues);
            for (String name : table.key().columns()) {
                var column = columns.get(name);
                if (column != null && column.nullable()) add(issues, "NULLABLE_KEY", path + ".key", "Kimlik anahtarı NULL kabul edemez.");
                if (column != null && isLob(column.type())) add(issues, "LOB_KEY", path + ".key", "LOB kimlik anahtarı olamaz.");
            }
        }
        checkColumnReferences(table, table.matchColumns(), path + ".matchColumns", issues);
        for (String name : table.matchColumns()) {
            var column = columns.get(name);
            if (column != null && column.nullable()) add(issues, "NULLABLE_MATCH_KEY", path + ".matchColumns", "Eşleştirme anahtarı NULL kabul edemez.");
            if (column != null && isLob(column.type())) add(issues, "LOB_KEY", path + ".matchColumns", "LOB eşleştirme anahtarı olamaz.");
        }
        var strategy = table.idStrategy();
        if (strategy == null || strategy.type() == null) {
            add(issues, "MISSING_ID_STRATEGY", path + ".idStrategy", "Anahtar üretim stratejisi gereklidir.");
        } else if (strategy.type() == IdStrategyType.SEQUENCE && !validId(strategy.sequence())) {
            add(issues, "MISSING_SEQUENCE", path + ".idStrategy.sequence", "Mevcut sequence adı gereklidir.");
        } else if (strategy.type() != IdStrategyType.SEQUENCE && strategy.sequence() != null) {
            add(issues, "UNEXPECTED_SEQUENCE", path + ".idStrategy.sequence", "Bu stratejide sequence belirtilmez.");
        }
    }

    private void checkRoot(RootSelection root, int index, Map<TableId, TableProfile> tables,
                           Map<String, Relation> relations, List<ValidationIssue> issues) {
        String path = "$.roots[" + index + "]";
        var table = tables.get(root.table());
        if (table == null) { add(issues, "UNKNOWN_TABLE", path + ".table", "Tablo profilde bulunamadı."); return; }
        var columns = columnMap(table);
        if (root.filters().isEmpty()) add(issues, "UNFILTERED_ROOT", path + ".filters", "Başlangıç seçimi açık filtre gerektirir.");
        for (int i = 0; i < root.filters().size(); i++) {
            var filter = root.filters().get(i);
            String filterPath = path + ".filters[" + i + "]";
            var column = columns.get(filter.column());
            if (column == null) { add(issues, "UNKNOWN_COLUMN", filterPath, "Filtre kolonu bulunamadı."); continue; }
            if (filter.operator() == null) { add(issues, "MISSING_OPERATOR", filterPath, "Filtre işlemi gereklidir."); continue; }
            int count = filter.values().size();
            boolean arity = switch (filter.operator()) {
                case IS_NULL, IS_NOT_NULL -> count == 0;
                case IN -> count > 0 && count <= 1000;
                default -> count == 1;
            };
            if (!arity) add(issues, "FILTER_ARITY", filterPath, "Filtre değer sayısı işlemle uyumsuzdur.");
            if (isLob(column.type())) add(issues, "LOB_FILTER", filterPath, "LOB filtreleri bu sürümde desteklenmiyor.");
            for (var value : filter.values()) {
                if (value.value() == null || value.type() != column.type()) add(issues, "FILTER_VALUE_TYPE", filterPath, "Bind değeri kolon tipiyle uyumlu ve dolu olmalıdır.");
            }
        }
        for (int i = 0; i < root.relationPaths().size(); i++) {
            TableId cursor = root.table();
            var relationPath = root.relationPaths().get(i);
            String field = path + ".relationPaths[" + i + "]";
            if (relationPath.isEmpty() || relationPath.size() > 32) add(issues, "INVALID_PATH_LENGTH", field, "İlişki yolu uzunluğu geçersizdir.");
            for (String name : relationPath) {
                var relation = relations.get(name);
                if (relation == null) { add(issues, "UNKNOWN_RELATION", field, "İlişki profilde bulunamadı."); break; }
                if (!cursor.equals(relation.from())) { add(issues, "DISCONNECTED_PATH", field, "İlişki yolu mevcut tablodan devam etmiyor."); break; }
                cursor = relation.to();
            }
        }
    }

    private void checkRelationTypes(Relation relation, Map<TableId, TableProfile> tables, String path, List<ValidationIssue> issues) {
        var from = tables.get(relation.from()); var to = tables.get(relation.to());
        if (from == null || to == null || relation.fromColumns().size() != relation.toColumns().size()) return;
        var fromColumns = columnMap(from); var toColumns = columnMap(to);
        for (int i = 0; i < relation.fromColumns().size(); i++) {
            var a = fromColumns.get(relation.fromColumns().get(i)); var b = toColumns.get(relation.toColumns().get(i));
            if (a != null && b != null && (a.type() != b.type() || isLob(a.type()))) add(issues, "RELATION_TYPE", path, "İlişki kolon tipleri eşleşmelidir ve LOB olamaz.");
        }
    }

    private void checkColumnReferences(TableProfile table, List<String> names, String path, List<ValidationIssue> issues) {
        if (table == null) { add(issues, "UNKNOWN_TABLE", path, "İlişki tablosu profilde bulunamadı."); return; }
        if (names.stream().distinct().count() != names.size()) add(issues, "DUPLICATE_COLUMN", path, "Kolon referansı yineleniyor.");
        var columns = columnMap(table);
        for (String name : names) if (!columns.containsKey(name)) add(issues, "UNKNOWN_COLUMN", path, "Kolon profilde bulunamadı.");
    }

    private void checkLimits(TransferLimits limits, List<ValidationIssue> issues) {
        var max = TransferLimits.defaults();
        if (limits.maxRows() < 1 || limits.maxRows() > max.maxRows()
                || limits.maxUncompressedBytes() < 1 || limits.maxUncompressedBytes() > max.maxUncompressedBytes()
                || limits.maxRowBytes() < 1 || limits.maxRowBytes() > max.maxRowBytes()
                || limits.maxLobBytes() < 1 || limits.maxLobBytes() > max.maxLobBytes()
                || limits.chunkBytes() < 1 || limits.chunkBytes() > max.chunkBytes()) {
            add(issues, "LIMIT_OUT_OF_RANGE", "$.limits", "Limit ilk sürümün doğrulama aralığı dışındadır.");
        }
        if (limits.maxRowBytes() > limits.chunkBytes() || limits.chunkBytes() > limits.maxUncompressedBytes()
                || limits.maxLobBytes() > limits.maxUncompressedBytes()) {
            add(issues, "INCONSISTENT_LIMITS", "$.limits", "Satır, parça ve toplam boyut limitleri uyumsuzdur.");
        }
    }

    private Map<String, ColumnRule> columnMap(TableProfile table) {
        var result = new HashMap<String, ColumnRule>();
        table.columns().forEach(column -> result.putIfAbsent(column.name(), column));
        return result;
    }
    private boolean isLob(OracleType type) { return type == OracleType.BLOB || type == OracleType.CLOB || type == OracleType.NCLOB; }
    private boolean validIdentifier(String name) { return OracleIdentifier.valid(name); }
    private boolean validId(TableId id) { return id != null && validIdentifier(id.owner()) && validIdentifier(id.name()); }
    private void add(List<ValidationIssue> issues, String code, String path, String message) { issues.add(new ValidationIssue(code, path, message)); }
}
