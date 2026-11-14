package datatransfer.oracle;

import datatransfer.model.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer UPDATE audit izninin anahtar ve ilişki korumasını yapay metadata ile sınar.
 * Canlı trigger çalıştırmaz. Üreteç ve profil beyanı uyuşmadan izin verilmesini engeller.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OracleUpdatePolicyTest {
    private final TableId id=new TableId("APP","ITEMS");
    @Test void permitsOnlyExplicitEnabledUpdateGeneration() {
        assertEquals(Set.of("AUDIT_NUMBER"),check("AUDIT_NUMBER",List.of(),List.of(),List.of(),List.of(),"UPDATE",true));
        for(String event:List.of("INSERT","DELETE"))assertThrows(IllegalArgumentException.class,()->check("AUDIT_NUMBER",List.of(),List.of(),List.of(),List.of(),event,true));
        assertThrows(IllegalArgumentException.class,()->check("AUDIT_NUMBER",List.of(),List.of(),List.of(),List.of(),"UPDATE",false));
        assertThrows(IllegalArgumentException.class,()->check(null,List.of(),List.of(),List.of(),List.of(),"UPDATE",true));
    }
    @Test void cannotGenerateStableMatchOrConstraintKeysOnUpdate() {
        assertThrows(IllegalArgumentException.class,()->check("ID",List.of(),List.of(),List.of(),List.of(),"UPDATE",true));
        assertThrows(IllegalArgumentException.class,()->check("AUDIT_NUMBER",List.of("AUDIT_NUMBER"),List.of(),List.of(),List.of(),"UPDATE",true));
        for(String type:List.of("P","U","R")) {
            var constraint=new ConstraintMetadata("APP","KEY_C",type,List.of("AUDIT_NUMBER"),true,true,false,false,null,List.of(),null);
            assertThrows(IllegalArgumentException.class,()->check("AUDIT_NUMBER",List.of(),List.of(constraint),List.of(),List.of(),"UPDATE",true));
        }
        var index=new IndexMetadata("APP","KEY_I",true,"NORMAL","VALID",List.of("AUDIT_NUMBER"),false);
        assertThrows(IllegalArgumentException.class,()->check("AUDIT_NUMBER",List.of(),List.of(),List.of(index),List.of(),"UPDATE",true));
    }
    @Test void cannotGenerateEitherEndOfALogicalReference() {
        var other=new TableId("APP","PARENT");
        var outgoing=new Relation("parent",id,List.of("AUDIT_NUMBER"),other,List.of("ID"),RelationDirection.CHILD_TO_PARENT,RelationKind.LOGICAL);
        var incoming=new Relation("child",other,List.of("ID"),id,List.of("AUDIT_NUMBER"),RelationDirection.CHILD_TO_PARENT,RelationKind.LOGICAL);
        for(var relation:List.of(outgoing,incoming))assertThrows(IllegalArgumentException.class,()->check("AUDIT_NUMBER",List.of(),List.of(),List.of(),List.of(relation),"UPDATE",true));
    }
    private Set<String> check(String generated,List<String> match,List<ConstraintMetadata> constraints,List<IndexMetadata> indexes,List<Relation> relations,String event,boolean enabled) {
        var rules=List.of(rule("ID",generated),rule("AUDIT_NUMBER",generated));
        var definition=new TableProfile(id,id,new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),rules,match,new IdStrategy(IdStrategyType.PRESERVE,null));
        var profile=new Profile(1,"update-policy",List.of(definition),List.of(),relations,TransferLimits.defaults());
        var trigger=new TriggerMetadata("APP","AUDIT_TRG","BEFORE EACH ROW",event,enabled,true,"0".repeat(64),Set.of(generated==null?"AUDIT_NUMBER":generated));
        var table=new TableMetadata(id,false,Map.of("ID",column("ID"),"AUDIT_NUMBER",column("AUDIT_NUMBER")),constraints,indexes,List.of(trigger),true,true,Set.of(),Set.of());
        var identity=new TargetIdentity("db","db",null,"service","APP","APP",19,"19.0","23");
        return OracleUpdatePolicy.columns(profile,new MetadataSnapshot(identity,MetadataSide.TARGET,Map.of(id,table),Map.of(),List.of(),Instant.EPOCH),id);
    }
    private ColumnRule rule(String name,String generated){return new ColumnRule(name,OracleType.NUMBER,false,true,false,false,null,false,name.equals(generated));}
    private ColumnMetadata column(String name){return new ColumnMetadata(name,"NUMBER",null,22,null,null,0,null,false,1,false,false,false,null,null,false,null,null);}
}
