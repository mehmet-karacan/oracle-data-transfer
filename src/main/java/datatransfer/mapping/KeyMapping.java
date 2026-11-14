package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.codec.EncodedValue;
import datatransfer.conflict.TargetRowId;
import datatransfer.decision.DecisionAction;
import java.util.*;

/**
 * Oracle Data Transfer kaynak kaydını gerçek hedef anahtarına ve referans verilebilen kolon değerlerine bağlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record KeyMapping(UUID packageId,SourceRowId source,TargetRowId target,DecisionAction action,MappingState state,Map<String,EncodedValue> referenceValues) {
    public KeyMapping {
        Objects.requireNonNull(packageId);Objects.requireNonNull(source);Objects.requireNonNull(target);Objects.requireNonNull(action);Objects.requireNonNull(state);
        referenceValues=Map.copyOf(referenceValues);
        if(referenceValues.values().stream().anyMatch(v->v.lob()!=null))throw new IllegalArgumentException("Referans eşlemesi LOB taşıyamaz.");
        for(int i=0;i<target.key().columns().size();i++) {
            var value=referenceValues.get(target.key().columns().get(i));
            if(value==null||!new OracleValue(value.type(),value.value()).equals(target.key().values().get(i)))throw new IllegalArgumentException("Hedef anahtarı referans değerleriyle uyuşmuyor.");
        }
    }
    @Override public String toString(){return "KeyMapping[action="+action+", state="+state+", referenceCount="+referenceValues.size()+"]";}
}
