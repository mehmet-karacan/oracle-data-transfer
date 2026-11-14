package datatransfer.oracle;

import datatransfer.model.*;
import java.util.*;

/**
 * Oracle Data Transfer UPDATE trigger üretimini profilde açıkça işaretlenen skaler audit kolonlarıyla sınırlar.
 * Kayıt kimliği, eşleştirme, unique ve ilişki kolonlarını bu izinden çıkarır. Trigger gövde onayı ayrıca gerekir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleUpdatePolicy {
    private OracleUpdatePolicy(){}
    /** Profil ve canlı doğrulanmış metadata üzerinden UPDATE sırasında üretilebilen kolonları verir. SQL çalıştırmaz. */
    public static Set<String> columns(Profile profile,MetadataSnapshot metadata,TableId source) {
        var definition=profile.tables().stream().filter(t->t.table().equals(source)).findFirst().orElseThrow();
        var table=metadata.tables().get(definition.target());if(table==null)throw new IllegalArgumentException("UPDATE hedef metadata bilgisi eksik.");
        var protectedColumns=new HashSet<>(definition.key().columns());protectedColumns.addAll(definition.matchColumns());
        table.constraints().stream().filter(c->Set.of("P","U","R").contains(c.type())).forEach(c->protectedColumns.addAll(c.columns()));
        table.indexes().stream().filter(IndexMetadata::unique).forEach(i->protectedColumns.addAll(i.columns()));
        for(var relation:profile.relations()) {
            if(relation.from().equals(source))protectedColumns.addAll(relation.fromColumns());
            if(relation.to().equals(source))protectedColumns.addAll(relation.toColumns());
        }
        var triggered=new HashSet<String>();table.triggers().stream().filter(t->t.enabled()&&t.event().contains("UPDATE")).forEach(t->triggered.addAll(t.writtenColumns()));
        var allowed=new HashSet<String>();
        for(var rule:definition.columns())if(rule.targetGeneratedOnUpdate()) {
            var column=table.columns().get(rule.name());
            if(!rule.included()||rule.masked()||rule.unique()||Set.of(OracleType.BLOB,OracleType.CLOB,OracleType.NCLOB).contains(rule.type())
                ||column==null||column.identity()||column.virtualColumn()||protectedColumns.contains(rule.name())||!triggered.contains(rule.name()))
                throw new IllegalArgumentException("UPDATE üretim izni skaler audit kolonu ve etkin UPDATE üreteci gerektirir.");
            allowed.add(rule.name());
        }
        if(!allowed.containsAll(triggered))throw new IllegalArgumentException("UPDATE trigger'ın değiştirdiği kolonlar açık üretim iznine sahip değil.");
        return Set.copyOf(allowed);
    }
}
