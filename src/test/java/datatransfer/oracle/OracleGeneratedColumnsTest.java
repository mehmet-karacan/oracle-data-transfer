package datatransfer.oracle;

import datatransfer.model.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer hedef kolon üretim iznini yapay metadata ile sınar.
 * INSERT dışındaki trigger ve üreteçsiz profil beyanının yazma izni sayılmasını engeller.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OracleGeneratedColumnsTest {
    private final TableId id=new TableId("APP","ITEMS");
    @Test void requiresActualGeneratorForExplicitColumnPolicy() {
        for(String expression:Arrays.asList(null,"","NULL"," null "))assertThrows(IllegalArgumentException.class,()->OracleGeneratedColumns.forInsert(definition(false,true,IdStrategyType.PRESERVE),metadata(expression,List.of())));
        assertEquals(Set.of("EXTRA"),OracleGeneratedColumns.forInsert(definition(false,true,IdStrategyType.PRESERVE),metadata("42",List.of())));
    }
    @Test void onlyEnabledInsertTriggerCanGenerateTheExtraColumn() {
        for(var trigger:List.of(trigger("UPDATE",true),trigger("INSERT",false)))assertThrows(IllegalArgumentException.class,()->OracleGeneratedColumns.forInsert(definition(false,true,IdStrategyType.PRESERVE),metadata(null,List.of(trigger))));
        assertEquals(Set.of("EXTRA"),OracleGeneratedColumns.forInsert(definition(false,true,IdStrategyType.PRESERVE),metadata(null,List.of(trigger("INSERT OR UPDATE",true)))));
    }
    @Test void doesNotSilentlyAcceptAnInsertTriggerWritingAnUnmarkedExtraColumn() {
        assertThrows(IllegalArgumentException.class,()->OracleGeneratedColumns.forInsert(definition(false,false,IdStrategyType.PRESERVE),metadata(null,List.of(trigger("INSERT",true)))));
    }
    @Test void defaultExpressionDoesNotOverrideTheStableKeyStrategy() {
        var original=metadata("42",List.of());var columns=new HashMap<>(original.columns());columns.put("ID",column("ID","42"));
        var table=new TableMetadata(id,false,columns,List.of(),List.of(),List.of(),true,true,Set.of(),Set.of());
        assertThrows(IllegalArgumentException.class,()->OracleGeneratedColumns.forInsert(definition(true,false,IdStrategyType.PRESERVE),table));
    }
    private TableProfile definition(boolean keyGenerated,boolean extraGenerated,IdStrategyType strategy) {
        return new TableProfile(id,id,new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,false,null,keyGenerated),new ColumnRule("EXTRA",OracleType.NUMBER,false,true,false,false,null,extraGenerated)),List.of(),new IdStrategy(strategy,null));
    }
    private TableMetadata metadata(String expression,List<TriggerMetadata> triggers) {
        return new TableMetadata(id,false,Map.of("ID",column("ID",null),"EXTRA",column("EXTRA",expression)),List.of(),List.of(),triggers,true,true,Set.of(),Set.of());
    }
    private ColumnMetadata column(String name,String expression){return new ColumnMetadata(name,"NUMBER",null,22,null,null,0,null,false,1,false,false,false,null,null,false,expression,null);}
    private TriggerMetadata trigger(String event,boolean enabled){return new TriggerMetadata("APP","ITEM_TRIGGER","BEFORE EACH ROW",event,enabled,true,"0".repeat(64),Set.of("EXTRA"));}
}
