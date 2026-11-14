package datatransfer.conflict;

import datatransfer.codec.EncodedValue;
import java.util.*;

/**
 * Oracle Data Transfer önizlemesinde tek hedef kolonunun mevcut ve taşınacak değerini karşılaştırır.
 * Genel rapor metni değerleri gizler. LOB karşılaştırması içerik özeti ve uzunlukları kullanır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ColumnDiff(TargetRowId target,String column,EncodedValue incoming,EncodedValue existing) {
    public ColumnDiff {Objects.requireNonNull(target);Objects.requireNonNull(column);Objects.requireNonNull(incoming);Objects.requireNonNull(existing);}
    /** Aynı içerikte boş sonuç verir. Paket içi LOB kimliği farkını veri değişikliği saymaz. */
    public static Optional<ColumnDiff> between(TargetRowId target,String column,EncodedValue incoming,EncodedValue existing) {
        boolean equal=incoming.equals(existing);
        if(incoming.type()==existing.type()&&incoming.lob()!=null&&existing.lob()!=null) {
            var a=incoming.lob();var b=existing.lob();
            equal=a.byteLength()==b.byteLength()&&a.characterLength()==b.characterLength()&&a.sha256().equals(b.sha256());
        }
        return equal?Optional.empty():Optional.of(new ColumnDiff(target,column,incoming,existing));
    }
    @Override public String toString(){return "ColumnDiff[target="+target+", column="+column+", values=<redacted>]";}
}
