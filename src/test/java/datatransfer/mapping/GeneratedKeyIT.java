package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.archive.*;
import datatransfer.selection.SelectionPlanner;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.execution.*;
import datatransfer.recovery.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.sql.*;
import java.lang.reflect.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer identity ve trigger anahtarlarını gerçek RETURNING ve geçici LOB locator ile sınar.
 * Bileşen yazımlarını geri alır. Motorun commit testinden sonra yalnız kendi fixture kayıtlarını temizler.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GeneratedKeyIT {
    @TempDir static Path directory;
    private OracleTestFixture fixture;
    private OracleSession session;
    private VerifiedPackage verified;
    private ExecutionPlan plan;
    private final List<Object> locators=new ArrayList<>();
    private boolean injectUniqueConflict;
    @BeforeAll void setup()throws Exception {
        fixture=new OracleTestFixture();
        var connection=(Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{Connection.class},(proxy,method,args)->{
            try {
                Object result=method.invoke(fixture.connection(),args);if(Set.of("createBlob","createClob","createNClob").contains(method.getName()))locators.add(result);
                if(method.getName().equals("prepareStatement")&&args[0] instanceof String sql&&sql.startsWith("INSERT INTO "+q("_TI"))) {
                    var statement=(PreparedStatement)result;
                    return Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{PreparedStatement.class},(p,m,a)->{
                        try {
                            if(m.getName().equals("executeUpdate")&&injectUniqueConflict){injectUniqueConflict=false;fixture.execute("INSERT INTO "+q("_TI")+"(CODE) VALUES('I7')");}
                            return m.invoke(statement,a);
                        } catch(InvocationTargetException error){throw error.getCause();}
                    });
                }
                return result;
            }
            catch(InvocationTargetException error){throw error.getCause();}
        });session=new OracleSession(connection);
        String fields="CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,B BLOB,C CLOB,N NCLOB";
        fixture.createTable("_SI","ID NUMBER PRIMARY KEY,"+fields);fixture.createTableWithImmediateSegments("_TI","ID NUMBER GENERATED ALWAYS AS IDENTITY (START WITH 100) PRIMARY KEY,"+fields);
        fixture.createTable("_SG","ID NUMBER PRIMARY KEY,"+fields);fixture.createTableWithImmediateSegments("_TG","ID NUMBER PRIMARY KEY,"+fields);fixture.createSequence("_GSQ");fixture.createSequence("_CSQ");
        fixture.createTrigger("_TRG","BEFORE INSERT ON "+q("_TG")+" FOR EACH ROW BEGIN :NEW.ID := "+q("_GSQ")+".NEXTVAL + 1000; END;");
        fixture.createTable("_SC","ID NUMBER PRIMARY KEY,P_ID NUMBER NOT NULL,FOREIGN KEY(P_ID) REFERENCES "+q("_SI")+"(ID)");
        fixture.createTableWithImmediateSegments("_TC","ID NUMBER PRIMARY KEY,P_ID NUMBER NOT NULL,FOREIGN KEY(P_ID) REFERENCES "+q("_TI")+"(ID)");
        fixture.execute("INSERT INTO "+q("_SI")+" VALUES(7,'I7',HEXTORAW('00FF0102'),TO_CLOB('Çağrı 😀'),TO_NCLOB(N'ş😀'))");
        fixture.execute("INSERT INTO "+q("_SG")+" VALUES(8,'G8',HEXTORAW('ABCD'),EMPTY_CLOB(),TO_NCLOB(N'ü'))");
        fixture.execute("INSERT INTO "+q("_SC")+" VALUES(17,7)");fixture.connection().commit();
        for(String suffix:List.of("_SI","_TI","_SG","_TG","_SC","_TC"))fixture.awaitFlashbackReady(suffix);
        var tables=List.of(definition("_SI","_TI",true),definition("_SG","_TG",true),definition("_SC","_TC",false));
        var roots=tables.stream().map(t->new RootSelection(t.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.<List<String>>of())).toList();
        var profile=new Profile(1,"generated-mapping",tables,roots,List.of(),TransferLimits.defaults());var keys=new ArchiveTestKeys();var path=directory.resolve("generated.odtp");
        try(var selection=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),path);}
        verified=new PackageVerifier().verify(path,keys);var metadata=new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET);
        var approved=new HashSet<String>();metadata.tables().values().forEach(t->t.triggers().forEach(trigger->approved.add(trigger.bodyHash())));
        var preview=new ConflictScanner().preview(session,verified,profile,metadata,approved);
        var decisions=preview.rows().keySet().stream().map(id->new RowDecision(id,DecisionAction.INSERT_NEW,null,Set.of(),Set.of())).toList();
        plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,decisions),profile,verified);
    }
    @AfterEach void rollback()throws Exception {fixture.connection().rollback();locators.clear();injectUniqueConflict=false;}
    @AfterAll void cleanup()throws Exception {try{if(verified!=null)verified.close();}finally{if(fixture!=null)fixture.close();}}
    @Test void returnsIdentityKeyWithTemporaryLobBindAndUnblocksChildren()throws Exception {
        var store=allocate();var rewriter=new ReferenceRewriter();var parent=rewriter.rewrite(verified.readRow(id("_SI")),store);
        assertEquals(Set.of("ID"),parent.pendingColumns());assertFalse(parent.values().containsKey("ID"));
        assertThrows(IllegalStateException.class,()->rewriter.rewrite(verified.readRow(id("_SC")),store));
        var writer=new OracleInsertWriter(session);var inserted=writer.insert(parent,store,verified);
        assertTrue(Integer.parseInt(inserted.key().values().getFirst().value())>=100);assertTrue(inserted.pendingColumns().isEmpty());
        assertEquals(MappingState.WRITTEN,store.require(id("_SI")).state());assertFreedLocators(3);
        var child=rewriter.rewrite(verified.readRow(id("_SC")),store);assertEquals(inserted.key().values().getFirst().value(),child.values().get("P_ID").value());writer.insert(child,store,verified);
        assertLobs("_TI","I7",new byte[]{0,(byte)255,1,2},"Çağrı 😀","ş😀");
        assertThrows(IllegalStateException.class,()->writer.insert(parent,store,verified));
    }
    @Test void usesActualTriggerGeneratedIdWithEmptyClob()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(id("_SG")),store);
        var inserted=new OracleInsertWriter(session).insert(row,store,verified);String actual=inserted.key().values().getFirst().value();
        assertTrue(Integer.parseInt(actual)>=1100);assertNotEquals("8",actual);assertEquals(actual,store.require(id("_SG")).referenceValues().get("ID").value());
        assertLobs("_TG","G8",new byte[]{(byte)0xab,(byte)0xcd},"","ü");assertFreedLocators(3);
    }
    @Test void releasesTemporaryLobsOnRealUniqueConstraintFailure()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(id("_SI")),store);
        injectUniqueConflict=true;
        var error=assertThrows(SQLException.class,()->new OracleInsertWriter(session).insert(row,store,verified));assertEquals(1,error.getErrorCode());assertFreedLocators(3);
        assertThrows(IllegalStateException.class,()->store.require(id("_SI")));assertFalse(error.toString().contains("I7"));
    }
    @Test void preexistingUniqueConflictBlocksInsertBeforeLobAllocation()throws Exception {
        var store=allocate();var row=new ReferenceRewriter().rewrite(verified.readRow(id("_SI")),store);
        fixture.execute("INSERT INTO "+q("_TI")+"(CODE) VALUES('I7')");
        var failure=assertThrows(PlanValidationException.class,()->new OracleInsertWriter(session).insert(row,store,verified));
        assertTrue(failure.issues().stream().anyMatch(i->i.code().equals("MAPPED_UNIQUE_COLLISION")));assertTrue(locators.isEmpty());
        assertThrows(IllegalStateException.class,()->store.require(id("_SI")));
    }
    @Test void applyEngineCommitsIdentityTriggerAndLobsWithTheirActualReferences()throws Exception {
        var binding=RunBinding.from(UUID.randomUUID(),plan);var keys=new ArchiveTestKeys();
        try(var target=new OracleTestFixture();var guard=LocalRunGuard.acquire(directory.resolve("apply-claims"),binding);
            var journal=EncryptedRunJournal.create(directory.resolve("generated.odtj"),binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var result=new ApplyEngine().apply(new OracleSession(target.connection()),plan,verified,journal,guard);
            assertEquals(ApplyOutcome.COMMITTED,result.outcome(),result.failureCode());assertEquals(RunState.COMMITTED,journal.state());
            assertLobs("_TI","I7",new byte[]{0,(byte)255,1,2},"Çağrı 😀","ş😀");assertLobs("_TG","G8",new byte[]{(byte)0xab,(byte)0xcd},"","ü");
            try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_TC")+" C JOIN "+q("_TI")+" P ON C.P_ID=P.ID WHERE P.ID>=100");var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(1,rows.getInt(1));}
            try(var query=fixture.connection().prepareStatement("SELECT ID FROM "+q("_TG")+" WHERE CODE='G8'");var rows=query.executeQuery()){assertTrue(rows.next());assertTrue(rows.getInt(1)>=1100);}
        }finally {
            fixture.connection().rollback();fixture.execute("DELETE FROM "+q("_TC"));fixture.execute("DELETE FROM "+q("_TI"));fixture.execute("DELETE FROM "+q("_TG"));fixture.connection().commit();
        }
    }
    private void assertFreedLocators(int count) {
        assertEquals(count,locators.size());
        for(var locator:locators)if(locator instanceof Blob blob)assertThrows(SQLException.class,blob::length);else assertThrows(SQLException.class,((Clob)locator)::length);
    }
    private void assertLobs(String suffix,String code,byte[] binary,String text,String national)throws Exception {
        try(var query=fixture.connection().prepareStatement("SELECT B,C,N FROM "+q(suffix)+" WHERE CODE=?")) {
            query.setString(1,code);try(var result=query.executeQuery()) {
                assertTrue(result.next());var b=result.getBlob(1);var c=result.getClob(2);var n=result.getNClob(3);
                try{assertArrayEquals(binary,b.getBytes(1,(int)b.length()));assertEquals(text,c.getSubString(1,(int)c.length()));assertEquals(national,n.getSubString(1,(int)n.length()));}
                finally{b.free();c.free();n.free();}assertFalse(result.next());
            }
        }
    }
    private KeyMappingStore allocate()throws Exception {var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(session,store);for(var id:plan.rows().keySet())allocator.allocate(id);locators.clear();return store;}
    private SourceRowId id(String suffix){return plan.rows().keySet().stream().filter(id->id.table().equals(fixture.table(suffix))).findFirst().orElseThrow();}
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
    private TableProfile definition(String from,String to,boolean generated)throws Exception {
        var table=new OracleMetadataReader().inspectTable(session,fixture.table(from)).orElseThrow();
        var columns=table.columns().values().stream().map(c->new ColumnRule(c.name(),new OracleCapabilities().supportedType(c).orElseThrow(),c.nullable(),true,false,false)).toList();
        return new TableProfile(fixture.table(from),fixture.table(to),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),columns,generated?List.of("CODE"):List.of(),
            new IdStrategy(generated?IdStrategyType.IDENTITY_OR_TRIGGER:IdStrategyType.SEQUENCE,generated?null:fixture.table("_CSQ")));
    }
}
