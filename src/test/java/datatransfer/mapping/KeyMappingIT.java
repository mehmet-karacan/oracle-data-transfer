package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.archive.*;
import datatransfer.selection.SelectionPlanner;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer anahtar eşlemesini gerçek sequence ve doğrulanmış paket üzerinden sınar.
 * İş tablolarını kullanmaz. Yazılacak değerleri kendi Oracle fixture tablolarıyla karşılaştırır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KeyMappingIT {
    @TempDir static Path directory;
    private OracleTestFixture fixture;
    private OracleSession session;
    private VerifiedPackage verified;
    private ExecutionPlan plan;
    @BeforeAll void setup()throws Exception {
        fixture=new OracleTestFixture();session=new OracleSession(fixture.connection());
        String parent="ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,ALT NUMBER NOT NULL UNIQUE";
        fixture.createTable("_SP",parent);fixture.createTable("_TP",parent);
        fixture.createTable("_SC","ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,P_ID NUMBER NOT NULL,P_ALT NUMBER NOT NULL,FOREIGN KEY(P_ID) REFERENCES "+q("_SP")+"(ID),FOREIGN KEY(P_ALT) REFERENCES "+q("_SP")+"(ALT)");
        fixture.createTable("_TC","ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,P_ID NUMBER NOT NULL,P_ALT NUMBER NOT NULL,FOREIGN KEY(P_ID) REFERENCES "+q("_TP")+"(ID),FOREIGN KEY(P_ALT) REFERENCES "+q("_TP")+"(ALT)");
        fixture.createTable("_SX","P_ID NUMBER NOT NULL,LINE_NO NUMBER NOT NULL,PRIMARY KEY(P_ID,LINE_NO),FOREIGN KEY(P_ID) REFERENCES "+q("_SP")+"(ID)");
        fixture.createTable("_TX","P_ID NUMBER NOT NULL,LINE_NO NUMBER NOT NULL,PRIMARY KEY(P_ID,LINE_NO),FOREIGN KEY(P_ID) REFERENCES "+q("_TP")+"(ID)");
        fixture.createTable("_SG","ID NUMBER PRIMARY KEY,CP_P NUMBER NOT NULL,CP_LINE NUMBER NOT NULL,FOREIGN KEY(CP_P,CP_LINE) REFERENCES "+q("_SX")+"(P_ID,LINE_NO)");
        fixture.createTable("_TG","ID NUMBER PRIMARY KEY,CP_P NUMBER NOT NULL,CP_LINE NUMBER NOT NULL,FOREIGN KEY(CP_P,CP_LINE) REFERENCES "+q("_TX")+"(P_ID,LINE_NO)");
        fixture.createSequence("_PSQ");fixture.createSequence("_CSQ");
        fixture.execute("INSERT INTO "+q("_SP")+" VALUES(1,'P1',101)");fixture.execute("INSERT INTO "+q("_SP")+" VALUES(2,'P2',202)");
        fixture.execute("INSERT INTO "+q("_TP")+" VALUES(90,'P1',901)");
        fixture.execute("INSERT INTO "+q("_SC")+" VALUES(10,'C10',1,101)");fixture.execute("INSERT INTO "+q("_SC")+" VALUES(11,'C11',1,101)");fixture.execute("INSERT INTO "+q("_SC")+" VALUES(12,'C12',2,202)");
        fixture.execute("INSERT INTO "+q("_TC")+" VALUES(900,'EXISTING',90,901)");
        fixture.execute("INSERT INTO "+q("_SX")+" VALUES(2,5)");fixture.execute("INSERT INTO "+q("_SG")+" VALUES(13,2,5)");fixture.connection().commit();
        for(String suffix:List.of("_SP","_TP","_SC","_TC","_SX","_TX","_SG","_TG"))fixture.awaitFlashbackReady(suffix);
        var tables=List.of(definition("_SP","_TP",List.of("ID"),List.of("CODE"),IdStrategyType.SEQUENCE,"_PSQ"),
            definition("_SC","_TC",List.of("ID"),List.of("CODE"),IdStrategyType.SEQUENCE,"_CSQ"),
            definition("_SX","_TX",List.of("P_ID","LINE_NO"),List.of(),IdStrategyType.COMPOSITE,null),
            definition("_SG","_TG",List.of("ID"),List.of(),IdStrategyType.SEQUENCE,"_CSQ"));
        var roots=tables.stream().map(t->new RootSelection(t.table(),List.of(new FilterPredicate(t.key().columns().getFirst(),FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.<List<String>>of())).toList();
        var profile=new Profile(1,"key-mapping",tables,roots,List.of(),TransferLimits.defaults());var keys=new ArchiveTestKeys();var path=directory.resolve("mapping.odtp");
        try(var selection=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),path);}
        verified=new PackageVerifier().verify(path,keys);var preview=new ConflictScanner().preview(session,verified,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));
        var choices=preview.rows().entrySet().stream().map(e->e.getValue().match().candidates().isEmpty()?new RowDecision(e.getKey(),DecisionAction.INSERT_NEW,null,Set.of(),Set.of()):new RowDecision(e.getKey(),DecisionAction.SKIP_REUSE,e.getValue().match().candidates().getFirst().target(),Set.of(),Set.of())).toList();
        plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,choices),profile,verified);
    }
    @AfterAll void cleanup()throws Exception {try{if(verified!=null)verified.close();}finally{if(fixture!=null)fixture.close();}}
    @Test void remapsAllChildrenAndReferencedUniqueTuple()throws Exception {
        var store=allocate();var rewriter=new ReferenceRewriter();
        var parent=rewriter.rewrite(verified.readRow(id("_SP","1")),store);store.record(parent.mapping(plan.packageId(),MappingState.REUSED));
        for(String key:List.of("10","11")) {
            var child=rewriter.rewrite(verified.readRow(id("_SC",key)),store);
            assertEquals("90",child.values().get("P_ID").value());assertEquals("901",child.values().get("P_ALT").value());
            assertNotEquals(key,child.key().values().getFirst().value());
        }
        assertEquals("90",store.require(id("_SP","1")).target().key().values().getFirst().value());
        try(var query=fixture.connection().prepareStatement("SELECT P_ID,P_ALT FROM "+q("_TC")+" WHERE ID=900");var result=query.executeQuery()) {
            assertTrue(result.next());assertEquals(90,result.getInt(1));assertEquals(901,result.getInt(2));assertFalse(result.next());
        }
    }
    @Test void remapsCompositePrimaryAndForeignKeysWithoutDependingOnVisitOrder()throws Exception {
        var store=allocate();var rewriter=new ReferenceRewriter();
        var grandchild=rewriter.rewrite(verified.readRow(id("_SG","13")),store);
        var child=rewriter.rewrite(verified.readRow(id("_SX","2")),store);var parent=rewriter.rewrite(verified.readRow(id("_SP","2")),store);
        String generated=parent.key().values().getFirst().value();assertNotEquals("2",generated);
        assertEquals(List.of(new OracleValue(OracleType.NUMBER,generated),new OracleValue(OracleType.NUMBER,"5")),child.key().values());
        assertEquals(generated,grandchild.values().get("CP_P").value());assertEquals("5",grandchild.values().get("CP_LINE").value());
        assertEquals("2",verified.readRow(id("_SG","13")).values().get("CP_P").value());
    }
    @Test void blocksNewCompositeKeyWithoutAnyIndependentChangedPart()throws Exception {
        var parent=id("_SP","2");var choices=plan.decisions().rows().stream().map(d->d.source().equals(parent)?new RowDecision(parent,DecisionAction.INSERT_PRESERVE,null,Set.of(),Set.of()):d).toList();
        var failure=assertThrows(PlanValidationException.class,()->new DecisionPlanner().build(plan.preview(),DecisionSet.bind(plan.preview(),2,choices),plan.profile(),verified));
        assertTrue(failure.issues().stream().anyMatch(i->i.code().equals("NEW_KEY_UNRESOLVED")));
    }
    @Test void allocationIsIdempotentWithinOnePlanAndDoesNotInsertRows()throws Exception {
        var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,store);var source=id("_SP","2");
        var first=allocator.allocate(source);assertEquals(first,allocator.allocate(source));assertTrue(first.pendingColumns().isEmpty());
        try(var query=fixture.connection().prepareStatement("SELECT "+q("_PSQ")+".CURRVAL FROM DUAL");var result=query.executeQuery()) {
            assertTrue(result.next());assertEquals(first.values().get("ID").value(),result.getBigDecimal(1).toPlainString());
        }
        try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_TP")+" WHERE CODE='P2'");var result=query.executeQuery()) {assertTrue(result.next());assertEquals(0,result.getInt(1));}
        assertThrows(IllegalStateException.class,()->new ReferenceRewriter().rewrite(verified.readRow(id("_SC","12")),new KeyMappingStore(plan)));
    }
    @Test void immutableMappingCannotBeReassignedOrUsedForAnotherPlan()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(id("_SP","2")),store);var mapping=row.mapping(plan.packageId(),MappingState.ALLOCATED);
        store.record(mapping);store.record(mapping);store.record(row.mapping(plan.packageId(),MappingState.WRITTEN));
        assertEquals(MappingState.WRITTEN,store.require(row.source()).state());assertThrows(IllegalStateException.class,()->store.record(mapping));
        assertThrows(UnsupportedOperationException.class,()->store.snapshot().clear());assertThrows(UnsupportedOperationException.class,()->mapping.referenceValues().clear());
        assertThrows(IllegalArgumentException.class,()->store.record(row.mapping(UUID.randomUUID(),MappingState.ALLOCATED)));
        var changed=new DecisionPlanner().build(plan.preview(),DecisionSet.bind(plan.preview(),2,plan.decisions().rows()),plan.profile(),verified);
        assertThrows(IllegalArgumentException.class,()->store.requirePlan(changed));assertFalse(mapping.toString().contains("P2"));
    }
    @Test void mappingCannotReplaceAnAllocatedSequenceValue()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(id("_SP","2")),store);
        var references=new HashMap<>(row.referenceValues());references.put("ID",new datatransfer.codec.EncodedValue(OracleType.NUMBER,"999999",null));
        var wrong=new KeyMapping(plan.packageId(),row.source(),new TargetRowId(row.table(),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,"999999")))),row.action(),MappingState.ALLOCATED,references);
        assertThrows(IllegalArgumentException.class,()->store.record(wrong));assertTrue(store.snapshot().isEmpty());
    }
    @Test void reusedMappingCannotChangeTargetReferenceValues()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(id("_SP","1")),store);
        var references=new HashMap<>(row.referenceValues());references.put("ALT",new datatransfer.codec.EncodedValue(OracleType.NUMBER,"999999",null));
        var wrong=new KeyMapping(plan.packageId(),row.source(),new TargetRowId(row.table(),row.key()),row.action(),MappingState.REUSED,references);
        assertThrows(IllegalArgumentException.class,()->store.record(wrong));assertTrue(store.snapshot().isEmpty());
    }
    @Test void mappingCannotBypassAllocationInAnotherStore()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(id("_SP","2")),store);
        assertThrows(IllegalStateException.class,()->new KeyMappingStore(plan).record(row.mapping(plan.packageId(),MappingState.ALLOCATED)));
    }
    @Test void writesMixedMappingsAndPreservesExistingTargetChildren()throws Exception {
        var store=allocate();var order=new DependencyOrder().order(plan);var rewriter=new ReferenceRewriter();var writer=new OracleInsertWriter(session);
        try {
            for(var id:order.reused())store.record(rewriter.rewrite(verified.readRow(id),store).mapping(plan.packageId(),MappingState.REUSED));
            for(var group:order.groups())for(var id:group.rows())writer.insert(rewriter.rewrite(verified.readRow(id),store),store,verified);
            assertEquals(7,store.snapshot().size());
            try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_TC")+" c JOIN "+q("_TP")+" p ON c.P_ID=p.ID AND c.P_ALT=p.ALT WHERE c.CODE<>'EXISTING'");var result=query.executeQuery()) {assertTrue(result.next());assertEquals(3,result.getInt(1));}
            try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_TG")+" g JOIN "+q("_TX")+" x ON g.CP_P=x.P_ID AND g.CP_LINE=x.LINE_NO JOIN "+q("_TP")+" p ON x.P_ID=p.ID WHERE p.CODE='P2'");var result=query.executeQuery()) {assertTrue(result.next());assertEquals(1,result.getInt(1));}
            try(var query=fixture.connection().prepareStatement("SELECT P_ID,P_ALT FROM "+q("_TC")+" WHERE ID=900");var result=query.executeQuery()) {assertTrue(result.next());assertEquals(90,result.getInt(1));assertEquals(901,result.getInt(2));assertFalse(result.next());}
        } finally {fixture.connection().rollback();}
    }
    @Test void findsAnAllocatedIdCollisionBeforeWritingBusinessRows()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(id("_SP","2")),store);
        try {
            try(var insert=fixture.connection().prepareStatement("INSERT INTO "+q("_TP")+" VALUES(?,'OTHER',9999)")){insert.setBigDecimal(1,new java.math.BigDecimal(row.key().values().getFirst().value()));insert.executeUpdate();}
            var conflicts=new MappedConflictChecker(session,store).check(row);assertFalse(conflicts.isEmpty());assertEquals(row.key(),conflicts.getFirst().target().key());
            assertFalse(conflicts.getFirst().toString().contains("OTHER"));
            assertThrows(PlanValidationException.class,()->new MappedConflictChecker(session,store).requireNoConflicts(row));
            try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_TP")+" WHERE CODE='P2'");var result=query.executeQuery()){assertTrue(result.next());assertEquals(0,result.getInt(1));}
        } finally {fixture.connection().rollback();}
    }
    @Test void existingTargetDoesNotConflictWithItsOwnReuse()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(id("_SP","1")),store);
        assertTrue(new MappedConflictChecker(session,store).check(row).isEmpty());
    }
    @Test void detectsUniqueTupleCollisionCreatedOnlyByParentRemapping()throws Exception {
        String constraint=OracleIdentifier.quote(fixture.table("_MAPPED_UQ").name());
        fixture.execute("ALTER TABLE "+q("_TC")+" ADD CONSTRAINT "+constraint+" UNIQUE(P_ID,P_ALT)");fixture.awaitFlashbackReady("_TC");
        try {
            var preview=new ConflictScanner().preview(session,verified,plan.profile(),new OracleMetadataReader().inspect(session,plan.profile(),MetadataSide.TARGET));
            var choices=plan.decisions().rows().stream().map(d->d.source().equals(id("_SC","11"))?new RowDecision(d.source(),DecisionAction.SKIP_EXCLUDE,null,Set.of(),Set.of()):d).toList();
            var updated=new DecisionPlanner().build(preview,DecisionSet.bind(preview,2,choices),plan.profile(),verified);var store=new KeyMappingStore(updated);var allocator=new KeyAllocator(session,store);
            for(var choice:choices)if(choice.action()!=DecisionAction.SKIP_EXCLUDE)allocator.allocate(choice.source());
            var row=new ReferenceRewriter().rewrite(verified.readRow(id("_SC","10")),store);
            assertTrue(preview.rows().get(row.source()).match().candidates().isEmpty());
            var conflicts=new MappedConflictChecker(session,store).check(row);
            assertTrue(conflicts.stream().anyMatch(c->c.rule().columns().equals(List.of("P_ID","P_ALT"))&&c.target().key().values().getFirst().value().equals("900")));
        } finally {fixture.execute("ALTER TABLE "+q("_TC")+" DROP CONSTRAINT "+constraint);fixture.awaitFlashbackReady("_TC");}
    }
    private KeyMappingStore allocate()throws Exception {var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,store);for(var id:plan.rows().keySet())allocator.allocate(id);return store;}
    private SourceRowId id(String suffix,String first){return plan.rows().keySet().stream().filter(id->id.table().equals(fixture.table(suffix))&&id.key().values().getFirst().value().equals(first)).findFirst().orElseThrow();}
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
    private TableProfile definition(String from,String to,List<String> key,List<String> match,IdStrategyType strategy,String sequence)throws Exception {
        var table=new OracleMetadataReader().inspectTable(session,fixture.table(from)).orElseThrow();
        var columns=table.columns().values().stream().map(c->new ColumnRule(c.name(),new OracleCapabilities().supportedType(c).orElseThrow(),c.nullable(),true,false,false)).toList();
        return new TableProfile(fixture.table(from),fixture.table(to),new StableKey(KeyKind.PRIMARY_KEY,key),columns,match,new IdStrategy(strategy,sequence==null?null:fixture.table(sequence)));
    }
}
