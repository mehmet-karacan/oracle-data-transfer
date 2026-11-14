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
 * Oracle Data Transfer kaynak anahtarı korumasını gerçek sequence ilerleme yönüyle sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class PreserveKeyIT {
    @TempDir Path directory;
    private OracleTestFixture fixture;
    private OracleSession session;
    private VerifiedPackage verified;
    private ExecutionPlan plan;
    @AfterEach void cleanup()throws Exception {try{if(verified!=null)verified.close();}finally{if(fixture!=null)fixture.close();}}
    @Test void preservesKeyBehindAnUncachedAscendingSequence()throws Exception {
        setup(false);var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,store);
        var source=id("1");var allocation=allocator.allocate(source);assertTrue(allocation.pendingColumns().isEmpty());assertEquals(allocation,allocator.allocate(source));
        var row=new ReferenceRewriter().rewrite(verified.readRow(source),store);assertEquals("1",row.key().values().getFirst().value());
        new OracleInsertWriter(session).insert(row,store,verified);assertEquals("1",store.require(source).target().key().values().getFirst().value());
    }
    @Test void rejectsKeyInFutureSequenceRangeWithoutAdjustingGenerator()throws Exception {
        setup(false);var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,store);
        assertThrows(IllegalArgumentException.class,()->allocator.allocate(id("1000")));
        try(var query=fixture.connection().prepareStatement("SELECT "+q("_Q")+".NEXTVAL FROM DUAL");var result=query.executeQuery()) {assertTrue(result.next());assertEquals(101,result.getInt(1));}
        assertTrue(store.allocation(id("1000")).isEmpty());
    }
    @Test void rejectsCachedSequenceBeforeConsumingItsValues()throws Exception {
        setup(true);var allocator=new KeyAllocator(session,new KeyMappingStore(plan));assertThrows(IllegalArgumentException.class,()->allocator.allocate(id("1")));
        try(var query=fixture.connection().prepareStatement("SELECT "+q("_Q")+".NEXTVAL FROM DUAL");var result=query.executeQuery()) {assertTrue(result.next());assertEquals(100,result.getInt(1));}
    }
    @Test void discoversAndRejectsSessionScopedSequence()throws Exception {
        setup(false);fixture.execute("ALTER SEQUENCE "+q("_Q")+" SESSION");
        var metadata=new OracleMetadataReader().inspect(session,plan.profile(),MetadataSide.TARGET);
        assertTrue(metadata.sequences().get(fixture.table("_Q")).sessionScoped());
        assertFalse(new OracleCapabilities().check(metadata,plan.profile()).supported());
        assertThrows(IllegalArgumentException.class,()->new KeyAllocator(session,new KeyMappingStore(plan)));
    }
    @Test void descendingSequenceRejectsFutureValueAndAllowsAlreadyPassedValue()throws Exception {
        setup(false,"INCREMENT BY -1 MINVALUE -1000 MAXVALUE 2000",null);
        var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,store);
        assertThrows(IllegalArgumentException.class,()->allocator.allocate(id("1")));
        allocator.allocate(id("1000"));var row=new ReferenceRewriter().rewrite(verified.readRow(id("1000")),store);
        new OracleInsertWriter(session).insert(row,store,verified);assertEquals("1000",store.require(id("1000")).target().key().values().getFirst().value());
    }
    @Test void steppedSequenceAllowsOnlyValuesOutsideItsFutureProgression()throws Exception {
        setup(false,"INCREMENT BY 2",null);var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,store);
        try(var query=fixture.connection().prepareStatement("SELECT "+q("_Q")+".NEXTVAL FROM DUAL");var result=query.executeQuery()){assertTrue(result.next());assertEquals(101,result.getInt(1));}
        assertThrows(IllegalArgumentException.class,()->allocator.allocate(id("1001")));
        allocator.allocate(id("1000"));var row=new ReferenceRewriter().rewrite(verified.readRow(id("1000")),store);
        new OracleInsertWriter(session).insert(row,store,verified);assertEquals("1000",store.require(id("1000")).target().key().values().getFirst().value());
    }
    @Test void preservesAgainstTheActualDefaultSequence()throws Exception {
        setup(false,"","_Q");var store=new KeyMappingStore(plan);new KeyAllocator(session,store).allocate(id("1"));
        new OracleInsertWriter(session).insert(new ReferenceRewriter().rewrite(verified.readRow(id("1")),store),store,verified);
        assertEquals("1",store.require(id("1")).target().key().values().getFirst().value());
    }
    @Test void rejectsAnotherDefaultGeneratorBeforeSequenceConsumption()throws Exception {
        setup(false,"","_Q2");var store=new KeyMappingStore(plan);
        assertThrows(IllegalArgumentException.class,()->new KeyAllocator(session,store).allocate(id("1")));
        try(var query=fixture.connection().prepareStatement("SELECT "+q("_Q")+".NEXTVAL FROM DUAL");var result=query.executeQuery()){assertTrue(result.next());assertEquals(100,result.getInt(1));}
    }
    private void setup(boolean cached)throws Exception {
        setup(cached,"",null);
    }
    private void setup(boolean cached,String sequenceOptions,String defaultSequence)throws Exception {
        fixture=new OracleTestFixture();session=new OracleSession(fixture.connection());fixture.createTable("_S","ID NUMBER PRIMARY KEY");fixture.createTable("_T","ID NUMBER PRIMARY KEY");fixture.createSequence("_Q");
        if(cached)fixture.execute("ALTER SEQUENCE "+q("_Q")+" CACHE 20");
        if(!sequenceOptions.isEmpty())fixture.execute("ALTER SEQUENCE "+q("_Q")+" "+sequenceOptions);
        if(defaultSequence!=null){if(defaultSequence.equals("_Q2"))fixture.createSequence("_Q2");fixture.execute("ALTER TABLE "+q("_T")+" MODIFY ID DEFAULT "+q(defaultSequence)+".NEXTVAL");}
        fixture.execute("INSERT INTO "+q("_S")+" VALUES(1)");fixture.execute("INSERT INTO "+q("_S")+" VALUES(1000)");fixture.execute("INSERT INTO "+q("_S")+" VALUES(1001)");fixture.connection().commit();fixture.awaitFlashbackReady("_S");fixture.awaitFlashbackReady("_T");
        var table=new TableProfile(fixture.table("_S"),fixture.table("_T"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,false)),List.of(),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_Q")));
        var profile=new Profile(1,"preserve-sequence",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())),List.of(),TransferLimits.defaults());
        var keys=new ArchiveTestKeys();var path=directory.resolve("preserve.odtp");
        try(var selection=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),path);}
        verified=new PackageVerifier().verify(path,keys);var preview=new ConflictScanner().preview(session,verified,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));
        var choices=preview.rows().keySet().stream().map(id->new RowDecision(id,DecisionAction.INSERT_PRESERVE,null,Set.of(),Set.of())).toList();
        plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,choices),profile,verified);
    }
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
    private SourceRowId id(String value){return plan.rows().keySet().stream().filter(id->id.key().values().getFirst().value().equals(value)).findFirst().orElseThrow();}
}
