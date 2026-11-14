package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.codec.EncodedValue;
import datatransfer.conflict.TargetRowId;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer kayıt bağımlılıklarında birleşik unique referansı, açık dışlama ve paylaşılmış parent davranışını sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class DependencyGraphTest {
    private final TableId parent=new TableId("OWNER","PARENT"),child=new TableId("OWNER","CHILD");
    private final SourceDatabaseIdentity database=new SourceDatabaseIdentity("SRC","SRC","PDB");
    @Test void actualForeignKeysAreDependenciesEvenWithoutAnExplicitTraversalPath() {
        var graph=graph(false,rows(parentRow("1","A       ","1"),childRow("10","A           ","1"),childRow("11","A           ","1")));
        assertTrue(graph.problems().isEmpty());assertEquals(2,graph.edges().size());
        for(var edge:graph.edges()){assertEquals(id(parent,"1"),edge.parent());assertEquals(List.of("PCODE","PPART"),edge.childColumns());assertEquals(List.of("CODE","PART"),edge.parentColumns());}
    }
    @Test void skipExcludeRecomputesDependenciesWithoutSilentlyDroppingChildren() {
        var graph=graph(false,rows(parentRow("1","A       ","1"),childRow("10","A           ","1"),childRow("11","A           ","1")));
        var decisions=decisions(action(parent,"1",DecisionAction.SKIP_EXCLUDE),action(child,"10",DecisionAction.SKIP_EXCLUDE),action(child,"11",DecisionAction.INSERT_PRESERVE));
        assertCode("EXCLUDED_PARENT",new DependencyValidator().validate(graph,decisions));
        decisions.put(id(child,"11"),action(child,"11",DecisionAction.SKIP_EXCLUDE));assertTrue(new DependencyValidator().validate(graph,decisions).valid());
    }
    @Test void sharedParentIsNotBlindlyExcludedWhenOneChildIsExcluded() {
        var graph=graph(false,rows(parentRow("1","A       ","1"),childRow("10","A           ","1"),childRow("11","A           ","1")));
        var decisions=decisions(action(parent,"1",DecisionAction.INSERT_PRESERVE),action(child,"10",DecisionAction.SKIP_EXCLUDE),action(child,"11",DecisionAction.INSERT_PRESERVE));
        assertTrue(new DependencyValidator().validate(graph,decisions).valid());assertEquals(3,decisions.size());
        assertEquals(DecisionAction.INSERT_PRESERVE,decisions.get(id(parent,"1")).action());
    }
    @Test void existingChildReuseAndUnrelatedUpdateDoNotRequireTheSourceParent() {
        var graph=graph(false,rows(parentRow("1","A       ","1"),childRow("10","A           ","1")));
        var reuse=new RowDecision(id(child,"10"),DecisionAction.SKIP_REUSE,new TargetRowId(child,key("90")),Set.of(),Set.of());
        assertTrue(new DependencyValidator().validate(graph,decisions(action(parent,"1",DecisionAction.SKIP_EXCLUDE),reuse)).valid());
        var update=new RowDecision(id(child,"10"),DecisionAction.UPDATE,reuse.target(),Set.of("NOTE"),Set.of());
        assertTrue(new DependencyValidator().validate(graph,decisions(action(parent,"1",DecisionAction.SKIP_EXCLUDE),update)).valid());
        update=new RowDecision(id(child,"10"),DecisionAction.UPDATE,reuse.target(),Set.of("PCODE","PPART"),Set.of());
        assertCode("EXCLUDED_PARENT",new DependencyValidator().validate(graph,decisions(action(parent,"1",DecisionAction.SKIP_EXCLUDE),update)));
    }
    @Test void partiallyNullForeignKeyDoesNotCreateADependency() {
        var graph=graph(false,rows(childRow("10","A           ",null)));
        assertTrue(graph.edges().isEmpty());assertTrue(graph.problems().isEmpty());
        assertTrue(new DependencyValidator().validate(graph,decisions(action(child,"10",DecisionAction.INSERT_PRESERVE))).valid());
    }
    @Test void missingOrAmbiguousParentBlocksOnlyRowsThatWouldWriteTheReference() {
        var missing=graph(false,rows(childRow("10","A           ","1")));
        assertCode("MISSING_PARENT",new DependencyValidator().validate(missing,decisions(action(child,"10",DecisionAction.INSERT_PRESERVE))));
        assertTrue(new DependencyValidator().validate(missing,decisions(action(child,"10",DecisionAction.SKIP_EXCLUDE))).valid());
        var duplicate=graph(false,rows(parentRow("1","A       ","1"),parentRow("2","A       ","1"),childRow("10","A           ","1")));
        assertCode("AMBIGUOUS_PARENT",new DependencyValidator().validate(duplicate,decisions(action(parent,"1",DecisionAction.INSERT_PRESERVE),action(parent,"2",DecisionAction.INSERT_PRESERVE),action(child,"10",DecisionAction.INSERT_PRESERVE))));
    }
    @Test void logicalParentToChildPathStillProducesAChildToParentDependency() {
        var graph=graph(true,rows(parentRow("1","A       ","1"),childRow("10","A           ","1")));
        assertEquals(1,graph.edges().size());assertEquals(RelationKind.LOGICAL,graph.edges().getFirst().kind());
        assertEquals(id(parent,"1"),graph.edges().getFirst().parent());assertEquals(id(child,"10"),graph.edges().getFirst().child());
    }
    @Test void everySourceRequiresAnExplicitDecisionAndUnknownRowsAreRejected() {
        var graph=graph(false,rows(parentRow("1","A       ","1")));
        assertCode("DECISION_REQUIRED",new DependencyValidator().validate(graph,Map.of()));
        assertCode("UNKNOWN_DECISION",new DependencyValidator().validate(graph,decisions(action(parent,"1",DecisionAction.SKIP_EXCLUDE),action(child,"99",DecisionAction.SKIP_EXCLUDE))));
    }
    private DependencyGraph graph(boolean logical,Map<SourceRowId,RowEnvelope> rows) {
        var p=metadata(parent,false);var c=metadata(child,!logical);var definitions=List.of(definition(p),definition(c));
        var relations=logical?List.of(new Relation("children",parent,List.of("CODE","PART"),child,List.of("PCODE","PPART"),RelationDirection.PARENT_TO_CHILD,RelationKind.LOGICAL)):List.<Relation>of();
        var profile=new Profile(1,"dependency-test",definitions,List.of(new RootSelection(parent,List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())),relations,TransferLimits.defaults());
        var identity=new TargetIdentity("SRC","SRC","PDB","SERVICE","USER","OWNER",19,"19","driver");
        return DependencyGraph.build(profile,new MetadataSnapshot(identity,MetadataSide.SOURCE,Map.of(parent,p,child,c),Map.of(),List.of(),Instant.EPOCH),rows);
    }
    private TableProfile definition(TableMetadata table) {
        var columns=table.columns().values().stream().map(c->new ColumnRule(c.name(),OracleType.valueOf(c.dataType()),c.nullable(),true,false,false)).toList();
        return new TableProfile(table.table(),table.table(),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),columns,List.of(),new IdStrategy(IdStrategyType.PRESERVE,null));
    }
    private TableMetadata metadata(TableId table,boolean physicalFk) {
        boolean isParent=table.equals(parent);var columns=new LinkedHashMap<String,ColumnMetadata>();
        for(String name:isParent?List.of("ID","CODE","PART"):List.of("ID","PCODE","PPART","NOTE")) {
            String type=name.endsWith("CODE")?"CHAR":name.equals("NOTE")?"VARCHAR2":"NUMBER";
            columns.put(name,new ColumnMetadata(name,type,null,type.equals("NUMBER")?22:48,null,null,type.equals("NUMBER")?0:isParent?8:12,"C",!isParent&&!name.equals("ID"),columns.size()+1,false,false,false,null,null,false,null,type.equals("NUMBER")?null:"USING_NLS_COMP"));
        }
        var constraints=new ArrayList<ConstraintMetadata>();constraints.add(new ConstraintMetadata("OWNER","PK_"+table.name(),"P",List.of("ID"),true,true,false,false,null,List.of(),null));
        if(isParent)constraints.add(new ConstraintMetadata("OWNER","UQ_PARENT","U",List.of("CODE","PART"),true,true,false,false,null,List.of(),null));
        if(physicalFk)constraints.add(new ConstraintMetadata("OWNER","FK_PARENT","R",List.of("PCODE","PPART"),true,true,false,false,parent,List.of("CODE","PART"),"NO ACTION"));
        return new TableMetadata(table,false,columns,constraints,List.of(),List.of(),true,true,Set.of(),Set.of());
    }
    private RowEnvelope parentRow(String id,String code,String part){return new RowEnvelope(1,id(parent,id),Map.of("ID",value(OracleType.NUMBER,id),"CODE",value(OracleType.CHAR,code),"PART",value(OracleType.NUMBER,part)));}
    private RowEnvelope childRow(String id,String code,String part){return new RowEnvelope(1,id(child,id),Map.of("ID",value(OracleType.NUMBER,id),"PCODE",value(OracleType.CHAR,code),"PPART",value(OracleType.NUMBER,part),"NOTE",value(OracleType.VARCHAR2,"note")));}
    private Map<SourceRowId,RowEnvelope> rows(RowEnvelope... rows){var result=new LinkedHashMap<SourceRowId,RowEnvelope>();for(var row:rows)result.put(row.id(),row);return result;}
    private RowDecision action(TableId table,String id,DecisionAction action){return new RowDecision(id(table,id),action,null,Set.of(),Set.of());}
    private Map<SourceRowId,RowDecision> decisions(RowDecision... rows){var result=new LinkedHashMap<SourceRowId,RowDecision>();for(var row:rows)result.put(row.source(),row);return result;}
    private SourceRowId id(TableId table,String id){return new SourceRowId(database,table,key(id));}
    private KeyTuple key(String id){return new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,id)));}
    private EncodedValue value(OracleType type,String text){return new EncodedValue(type,text,null);}
    private void assertCode(String code,datatransfer.profile.ValidationResult result){assertTrue(result.issues().stream().anyMatch(i->i.code().equals(code)),()->"Missing issue "+code);}
}
