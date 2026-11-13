package datatransfer.selection;

import datatransfer.model.*;
import datatransfer.oracle.*;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.stream.Collectors;
import static datatransfer.oracle.OracleTestFixture.column;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer izinli yollarını gerçek Oracle üzerindeki sipariş ve ortak parent kayıtlarıyla sınar.
 * Seçilmemiş siparişler ve farklı başlangıç yolları seçim kapsamını genişletmemelidir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SelectionIT {
    private OracleTestFixture fixture;
    private OracleSession session;
    private Profile base;
    private final SelectionPlanner planner=new SelectionPlanner();
    private final OracleMetadataReader metadataReader=new OracleMetadataReader();

    @BeforeAll void setup() throws Exception {
        fixture=new OracleTestFixture();session=new OracleSession(fixture.connection());
        fixture.createTable("_R","ID NUMBER PRIMARY KEY");
        fixture.createTable("_C","ID NUMBER PRIMARY KEY, REGION_ID NUMBER NOT NULL REFERENCES "+q("_R")+"(ID)");
        fixture.createTable("_O","ID NUMBER PRIMARY KEY, CUSTOMER_ID NUMBER NOT NULL REFERENCES "+q("_C")+"(ID), LABEL VARCHAR2(80)");
        fixture.createTable("_P","ID NUMBER PRIMARY KEY");
        fixture.createTable("_L","ID NUMBER PRIMARY KEY, ORDER_ID NUMBER NOT NULL REFERENCES "+q("_O")+"(ID), PRODUCT_ID NUMBER REFERENCES "+q("_P")+"(ID)");
        fixture.execute("INSERT INTO "+q("_R")+" VALUES(10)");fixture.execute("INSERT INTO "+q("_R")+" VALUES(20)");
        fixture.execute("INSERT INTO "+q("_C")+" VALUES(1,10)");fixture.execute("INSERT INTO "+q("_C")+" VALUES(2,20)");
        for(int id:new int[]{7,8,9,101})fixture.execute("INSERT INTO "+q("_P")+" VALUES("+id+")");
        for(int id:new int[]{101,102,103,104})fixture.execute("INSERT INTO "+q("_O")+" VALUES("+id+","+(id==104?2:1)+",'before')");
        fixture.execute("INSERT INTO "+q("_L")+" VALUES(1001,101,7)");fixture.execute("INSERT INTO "+q("_L")+" VALUES(1002,102,7)");
        fixture.execute("INSERT INTO "+q("_L")+" VALUES(1003,103,8)");fixture.execute("INSERT INTO "+q("_L")+" VALUES(1004,104,NULL)");
        fixture.connection().commit();
        var tables=List.of(table("_O","CUSTOMER_ID","LABEL"),table("_C","REGION_ID"),table("_L","ORDER_ID","PRODUCT_ID"),table("_P"),table("_R"));
        var relations=List.of(relation("order-customer","_O","CUSTOMER_ID","_C","ID",RelationDirection.CHILD_TO_PARENT),
            relation("order-lines","_O","ID","_L","ORDER_ID",RelationDirection.PARENT_TO_CHILD),
            relation("line-product","_L","PRODUCT_ID","_P","ID",RelationDirection.CHILD_TO_PARENT),
            relation("customer-region","_C","REGION_ID","_R","ID",RelationDirection.CHILD_TO_PARENT),
            relation("customer-orders","_C","ID","_O","CUSTOMER_ID",RelationDirection.PARENT_TO_CHILD));
        base=new Profile(1,"selection-test",tables,List.of(root(List.of("101","102"),List.of(List.of("order-customer"),List.of("order-lines","line-product")))),relations,null);
        for(String suffix:List.of("_R","_C","_O","_P","_L"))fixture.awaitFlashbackReady(suffix);
    }
    @AfterAll void cleanup() throws Exception { if(fixture!=null)fixture.close(); }

    @Test void keepsPathScopedTraversalAndDeduplicatesSharedParent() throws Exception {
        try(var result=select(base)) {
            assertEquals(Set.of("101","102"),ids(result,"_O"));
            assertEquals(Set.of("1"),ids(result,"_C"));assertEquals(Set.of("1001","1002"),ids(result,"_L"));
            assertEquals(Set.of("7"),ids(result,"_P"));assertEquals(Set.of(),ids(result,"_R"));
            assertEquals(6,result.rows().size());assertTrue(result.scn()>0);
            assertTrue(result.traces().stream().anyMatch(t->t.path().equals(List.of("order-lines","line-product"))&&t.rowCount()==1));
        }
    }
    @Test void doesNotGrantAnotherRootsPathToPreviouslySelectedParent() throws Exception {
        var profile=withRoots(List.of(root(List.of("101"),List.of(List.of("order-customer"))),
            root(List.of("104"),List.of(List.of("order-customer","customer-region")))));
        try(var result=select(profile)) {
            assertEquals(Set.of("1","2"),ids(result,"_C"));assertEquals(Set.of("20"),ids(result,"_R"));
            assertEquals(Set.of("101","104"),ids(result,"_O"));
        }
    }
    @Test void revisitsSharedParentWhenAnotherPathAuthorizesContinuation() throws Exception {
        var profile=withRoots(List.of(root(List.of("101"),List.of(List.of("order-customer"))),
            root(List.of("102"),List.of(List.of("order-customer","customer-region")))));
        try(var result=select(profile)) { assertEquals(Set.of("10"),ids(result,"_R"));assertEquals(Set.of("1"),ids(result,"_C")); }
    }
    @Test void nullableForeignKeyDoesNotFetchUnrelatedParents() throws Exception {
        try(var result=select(withRoots(List.of(root(List.of("104"),List.of(List.of("order-lines","line-product"))))))) {
            assertEquals(Set.of("1004"),ids(result,"_L"));assertTrue(ids(result,"_P").isEmpty());
        }
    }
    @Test void boundedCycleOnlyFollowsTheExplicitPath() throws Exception {
        var profile=withRoots(List.of(root(List.of("101"),List.of(List.of("order-customer","customer-orders","order-customer")))));
        try(var result=select(profile)) {
            assertEquals(Set.of("101","102","103"),ids(result,"_O"));assertEquals(Set.of("1"),ids(result,"_C"));
            assertEquals(4,result.rows().size());
        }
    }
    @Test void enforcesGlobalUniqueRowAndProjectionByteLimits() throws Exception {
        var defaults=TransferLimits.defaults();
        var six=new TransferLimits(6,defaults.maxUncompressedBytes(),defaults.maxRowBytes(),defaults.maxLobBytes(),defaults.chunkBytes());
        try(var result=select(withLimits(six))) { assertEquals(6,result.rows().size()); }
        var five=new TransferLimits(5,defaults.maxUncompressedBytes(),defaults.maxRowBytes(),defaults.maxLobBytes(),defaults.chunkBytes());
        assertThrows(SelectionReadException.class,()->select(withLimits(five)));
        assertThrows(SelectionReadException.class,()->select(withLimits(new TransferLimits(100,128,128,128,128))));
    }
    @Test void readsPayloadFromOriginalSnapshotAfterSelectionAndRejectsUnselectedRows() throws Exception {
        try(var result=select(base)) {
            var id=result.rows().keySet().stream().filter(key->key.table().equals(fixture.table("_O"))).findFirst().orElseThrow();
            fixture.execute("UPDATE "+q("_O")+" SET LABEL='after'");fixture.connection().commit();
            var labels=new ArrayList<String>();result.readRow(id,List.of("LABEL"),row->labels.add(row.getString(1)));
            assertEquals(List.of("before"),labels);
            var excluded=new SourceRowId(id.source(),id.table(),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,"103"))));
            assertThrows(IllegalArgumentException.class,()->result.readRow(excluded,List.of("LABEL"),row->fail()));
        } finally { fixture.execute("UPDATE "+q("_O")+" SET LABEL='before'");fixture.connection().commit(); }
    }
    @Test void supportsExplicitLogicalRelationAndRejectsMissingParent() throws Exception {
        var logical=new Relation("logical-parent",fixture.table("_O"),List.of("ID"),fixture.table("_P"),List.of("ID"),RelationDirection.CHILD_TO_PARENT,RelationKind.LOGICAL);
        var profile=new Profile(1,"logical-selection",base.tables(),List.of(root(List.of("101"),List.of(List.of("logical-parent")))),List.of(logical),null);
        try(var result=select(profile)) { assertEquals(Set.of("101"),ids(result,"_P"));assertEquals(2,result.rows().size()); }
        var missing=new Profile(1,profile.name(),profile.tables(),List.of(root(List.of("102"),List.of(List.of("logical-parent")))),profile.relations(),null);
        assertThrows(SelectionReadException.class,()->select(missing));
    }
    @Test void rejectsStaleOrWrongSideMetadataBeforeSelection() throws Exception {
        var current=metadataReader.inspect(session,base);
        var target=new MetadataSnapshot(current.identity(),MetadataSide.TARGET,current.tables(),current.sequences(),List.of(),current.inspectedAt());
        assertThrows(IllegalArgumentException.class,()->planner.select(session,base,target));
        var missing=new MetadataSnapshot(current.identity(),MetadataSide.SOURCE,Map.of(),Map.of(),List.of(),current.inspectedAt());
        assertThrows(IllegalArgumentException.class,()->planner.select(session,base,missing));
    }
    @Test void usesOneScnWhenParentChangesBetweenTraversalQueries() throws Exception {
        var changed=new java.util.concurrent.atomic.AtomicBoolean();
        var profile=withRoots(List.of(root(List.of("101"),List.of(List.of("order-customer","customer-region")))));
        var metadata=metadataReader.inspect(session,profile);
        var intercepted=interceptParentQuery(sql->{
            if(changed.compareAndSet(false,true)) {
                fixture.execute("UPDATE "+q("_C")+" SET REGION_ID=20 WHERE ID=1");fixture.connection().commit();
            }
            return fixture.connection().prepareStatement(sql);
        });
        try(var result=planner.select(intercepted,profile,metadata)) {
            assertTrue(changed.get());assertEquals(Set.of("10"),ids(result,"_R"));
        } finally { fixture.execute("UPDATE "+q("_C")+" SET REGION_ID=10 WHERE ID=1");fixture.connection().commit(); }
    }
    @Test void failsWhenUndoUnavailableWithoutReturningPartialSelectionOrRetrying() throws Exception {
        var attempts=new java.util.concurrent.atomic.AtomicInteger();
        var intercepted=interceptParentQuery(sql->{
            var real=fixture.connection().prepareStatement(sql);
            return (java.sql.PreparedStatement)java.lang.reflect.Proxy.newProxyInstance(java.sql.PreparedStatement.class.getClassLoader(),new Class<?>[]{java.sql.PreparedStatement.class},(proxy,method,args)->{
                if(method.getName().equals("executeQuery")) { attempts.incrementAndGet();throw new java.sql.SQLException("injected-secret","72000",1555); }
                try { return method.invoke(real,args); } catch(java.lang.reflect.InvocationTargetException error) { throw error.getCause(); }
            });
        });
        var error=assertThrows(SelectionReadException.class,()->planner.select(intercepted,base,metadataReader.inspect(session,base)));
        assertEquals(1555,error.getErrorCode());assertFalse(error.getMessage().contains("injected-secret"));assertEquals(1,attempts.get());
        assertFalse(fixture.connection().isClosed());
    }
    @Test void rejectsMetadataChangedSincePreview() throws Exception {
        var metadata=metadataReader.inspect(session,base);
        try {
            fixture.execute("ALTER TABLE "+q("_O")+" MODIFY LABEL DEFAULT 'later'");
            assertThrows(IllegalArgumentException.class,()->planner.select(session,base,metadata));
        } finally {
            fixture.execute("ALTER TABLE "+q("_O")+" MODIFY LABEL DEFAULT NULL");
            fixture.awaitFlashbackReady("_O");
        }
    }
    @Test void closingSelectionPreventsPayloadReadWithoutClosingSharedSession() throws Exception {
        var result=select(base);var id=result.rows().keySet().iterator().next();result.close();
        assertThrows(IllegalStateException.class,()->result.readRow(id,List.of("ID"),row->fail()));
        assertFalse(fixture.connection().isClosed());
    }

    private SelectionResult select(Profile profile) throws Exception { return planner.select(session,profile,metadataReader.inspect(session,profile)); }
    private OracleSession interceptParentQuery(StatementFactory factory) {
        var connection=(java.sql.Connection)java.lang.reflect.Proxy.newProxyInstance(java.sql.Connection.class.getClassLoader(),new Class<?>[]{java.sql.Connection.class},(proxy,method,args)->{
            if(method.getName().equals("prepareStatement")&&args[0] instanceof String sql&&sql.contains(" AS OF SCN ")&&sql.contains(q("_C")))return factory.create(sql);
            try { return method.invoke(fixture.connection(),args); } catch(java.lang.reflect.InvocationTargetException error) { throw error.getCause(); }
        });
        return new OracleSession(connection);
    }
    /**
     * Gerçek parent sorgusuna kontrollü değişiklik veya Oracle hata enjeksiyonu ekler.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    @FunctionalInterface private interface StatementFactory { java.sql.PreparedStatement create(String sql) throws Exception; }
    private Set<String> ids(SelectionResult result,String suffix) { return result.rows().keySet().stream().filter(id->id.table().equals(fixture.table(suffix))).map(id->id.key().values().getFirst().value()).collect(Collectors.toSet()); }
    private String q(String suffix) { return fixture.qualified(fixture.table(suffix)); }
    private TableProfile table(String suffix,String... extras) {
        var columns=new ArrayList<ColumnRule>();columns.add(column("ID",OracleType.NUMBER,false,true));
        for(String name:extras)columns.add(column(name,name.equals("LABEL")?OracleType.VARCHAR2:OracleType.NUMBER,name.equals("LABEL")||name.equals("PRODUCT_ID"),false));
        return fixture.profileTable(suffix,List.of("ID"),columns);
    }
    private Relation relation(String name,String from,String fromColumn,String to,String toColumn,RelationDirection direction) { return new Relation(name,fixture.table(from),List.of(fromColumn),fixture.table(to),List.of(toColumn),direction); }
    private RootSelection root(List<String> ids,List<List<String>> paths) { return new RootSelection(fixture.table("_O"),List.of(new FilterPredicate("ID",FilterOperator.IN,ids.stream().map(id->new OracleValue(OracleType.NUMBER,id)).toList())),paths); }
    private Profile withRoots(List<RootSelection> roots) { return new Profile(1,base.name(),base.tables(),roots,base.relations(),base.limits()); }
    private Profile withLimits(TransferLimits limits) { return new Profile(1,base.name(),base.tables(),base.roots(),base.relations(),limits); }
}
