package datatransfer.conflict;

import datatransfer.codec.EncodedValue;
import datatransfer.model.OracleValue;
import java.util.*;

/**
 * Oracle Data Transfer hedef adayını eşleşme nedeni ve seçili kolonlarının ön görüntüsüyle tutar.
 * LOB alanları içerik özeti taşır. Değerler yalnız yetkili operatör akışında kullanılmalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record MatchCandidate(TargetRowId target,MatchRule rule,Map<String,EncodedValue> preimage) {
    public MatchCandidate {
        Objects.requireNonNull(target);Objects.requireNonNull(rule);preimage=Map.copyOf(preimage);
        if(!preimage.keySet().containsAll(rule.columns()))throw new IllegalArgumentException("Adayın eşleşme kolonları eksik.");
        for(int i=0;i<target.key().columns().size();i++) {
            var value=preimage.get(target.key().columns().get(i));
            if(value==null||value.lob()!=null||!new OracleValue(value.type(),value.value()).equals(target.key().values().get(i)))
                throw new IllegalArgumentException("Aday anahtarı ön görüntüsüyle uyuşmuyor.");
        }
    }
    @Override public String toString(){return "MatchCandidate[target="+target+", rule="+rule+", preimage=<redacted>]";}
}
