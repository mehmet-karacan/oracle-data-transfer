package datatransfer.recovery;

import datatransfer.model.OracleIdentifier;
import datatransfer.model.TableId;
import java.util.Objects;
import java.util.Set;

/**
 * Oracle Data Transfer günlüğünde kaynak ve hedef tablo için onaylı UPDATE audit kolonlarını saklar.
 * Plan bağı bu izinleri profil ve metadata ile karşılaştırır. Kaynak veya hedef anahtar değeri taşımaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record UpdateGeneration(TableId source,TableId target,Set<String> columns) {
    public UpdateGeneration {
        Objects.requireNonNull(source);Objects.requireNonNull(target);columns=Set.copyOf(columns);
        if(columns.isEmpty()||columns.stream().anyMatch(c->!OracleIdentifier.valid(c)))throw new IllegalArgumentException("UPDATE audit kolon izni geçersiz.");
    }
}
