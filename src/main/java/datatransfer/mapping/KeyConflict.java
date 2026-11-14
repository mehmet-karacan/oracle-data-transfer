package datatransfer.mapping;

import datatransfer.model.SourceRowId;
import datatransfer.conflict.*;
import java.util.Objects;

/**
 * Oracle Data Transfer dönüşmüş değerlerinin hangi gerçek hedef anahtarıyla çakıştığını taşır.
 * Genel metin gösteriminde kayıt değerlerini açıklamaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record KeyConflict(SourceRowId source,TargetRowId target,MatchRule rule) {
    public KeyConflict {Objects.requireNonNull(source);Objects.requireNonNull(target);Objects.requireNonNull(rule);}
    @Override public String toString(){return "KeyConflict[kind="+rule.kind()+", columnCount="+rule.columns().size()+"]";}
}
