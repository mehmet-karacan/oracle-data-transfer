package datatransfer.conflict;

import datatransfer.model.*;
import java.util.Objects;

/**
 * Oracle Data Transfer önizlemesindeki hedef kaydı tablo ve gerçek anahtarıyla tanımlar.
 * Veritabanı kimliği önizlemede ayrıca tutulur. Genel metin gösterimi anahtar değerlerini gizler.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record TargetRowId(TableId table,KeyTuple key) {
    public TargetRowId {Objects.requireNonNull(table);Objects.requireNonNull(key);}
    @Override public String toString(){return "TargetRowId[table="+table+", key=<redacted>]";}
}
