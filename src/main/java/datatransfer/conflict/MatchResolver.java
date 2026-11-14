package datatransfer.conflict;

import datatransfer.model.SourceRowId;
import datatransfer.codec.EncodedValue;
import java.util.*;

/**
 * Oracle Data Transfer adaylarını gerçek hedef kimliğine göre değerlendirir ve örtük birleştirmeyi engeller.
 * Değer eşitliği sorgularını Oracle okuyucusu yapar. Bu sınıf PK eşitliğinden iş kimliği türetmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class MatchResolver {
    /** Tek kaydın bütün anahtar adaylarını değerlendirir. Tutarsız ön görüntüyü reddeder. */
    public MatchResolution resolve(SourceRowId source,List<MatchCandidate> candidates) {
        Objects.requireNonNull(source);candidates=List.copyOf(candidates);
        var targets=new HashMap<TargetRowId,Map<String,EncodedValue>>();
        for(var candidate:candidates) {
            var previous=targets.putIfAbsent(candidate.target(),candidate.preimage());
            if(previous!=null&&!previous.equals(candidate.preimage()))throw new IllegalArgumentException("Aynı hedefin ön görüntüleri tutarsız. Yeni önizleme gereklidir.");
        }
        MatchResolution.Status status;MatchResolution.Reason reason;
        if(targets.isEmpty()){status=MatchResolution.Status.NONE;reason=MatchResolution.Reason.NO_MATCH;}
        else if(targets.size()>1){status=MatchResolution.Status.AMBIGUOUS;reason=MatchResolution.Reason.DIFFERENT_TARGETS;}
        else if(candidates.stream().anyMatch(c->c.rule().kind()==MatchRule.Kind.BUSINESS_KEY)){
            status=MatchResolution.Status.VERIFIED;reason=MatchResolution.Reason.BUSINESS_MATCH;
        } else {status=MatchResolution.Status.UNVERIFIED;reason=MatchResolution.Reason.NO_BUSINESS_MATCH;}
        return new MatchResolution(source,status,reason,candidates);
    }
    /** Farklı kaynakların aynı hedefe yönelmesini bütün kayıtlar için belirsizlik olarak işaretler. */
    public Map<SourceRowId,MatchResolution> resolveAll(Map<SourceRowId,List<MatchCandidate>> candidates) {
        var resolutions=new LinkedHashMap<SourceRowId,MatchResolution>();
        var owners=new HashMap<TargetRowId,Set<SourceRowId>>();
        candidates.forEach((source,matches)->{
            var resolution=resolve(source,matches);resolutions.put(source,resolution);
            for(var candidate:resolution.candidates())owners.computeIfAbsent(candidate.target(),ignored->new HashSet<>()).add(source);
        });
        for(var shared:owners.values())if(shared.size()>1)for(var source:shared) {
            var previous=resolutions.get(source);
            resolutions.put(source,new MatchResolution(source,MatchResolution.Status.AMBIGUOUS,MatchResolution.Reason.SHARED_TARGET,previous.candidates()));
        }
        return Collections.unmodifiableMap(resolutions);
    }
}
