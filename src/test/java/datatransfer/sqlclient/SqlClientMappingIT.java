package datatransfer.sqlclient;

import datatransfer.archive.*;
import datatransfer.codec.*;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.mapping.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.selection.SelectionPlanner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import datatransfer.recovery.*;
import datatransfer.execution.ApplyOutcome;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer karma SQL kararlarını iki gerçek istemcide bileşik PK ve FK zinciriyle sınar.
 * Yalnız fixture tablolarını değiştirir. Her istemcinin transaction işi açık rollback ile geri alınır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class SqlClientMappingIT {
    @TempDir Path directory;
    private OracleTestFixture fixture;
    private VerifiedPackage source;
    private ExecutionPlan plan;
    @AfterEach void cleanup()throws Exception {try{if(source!=null)source.close();}finally{if(fixture!=null)fixture.close();}}

    @Test void bothClientsPreserveMixedDecisionsAndCompositeReferenceChain()throws Exception {
        prepare();var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(new OracleSession(fixture.connection()),store);
        for(var id:plan.rows().keySet())allocator.allocate(id);
        var artifact=new SqlScriptRenderer(OracleTextRules.read(fixture.connection())).render(plan,store,source);
        assertEquals(9,artifact.expectedStepCount());assertEquals(2,artifact.preflightOrder().size());
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            exchange(channel,"SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;");
            for(var id:artifact.preflightOrder()){var step=artifact.preflight(id);var image=step.newImage();channel.read(step.sql(),step.marker(),image);step.verify(image.values());}
            var results=new HashMap<SourceRowId,TargetRow>();var checkpoints=new ArrayList<SqlPostimage>();
            for(var id:artifact.operations()) {
                var step=artifact.operation(id);var image=step.newImage();channel.read(step.sql(),step.marker(),image);
                results.put(id,step.verify(image.values()));checkpoints.add(step.checkpoint(image.values()));
            }
            for(int original=1;original<=3;original++) {
                String mapped=original==1?"90":original==2?"91":"100";
                var parent=find(results,"_SP",Integer.toString(original));
                assertEquals(mapped,parent.key().values().getFirst().value());
                assertEquals(original==1?"keep":original==2?"incoming":"new",parent.values().get("NOTE").value());
                var child=find(results,"_SC",Integer.toString(original));
                assertEquals(List.of(new OracleValue(OracleType.NUMBER,mapped),new OracleValue(OracleType.NUMBER,"1")),child.key().values());
                var grandchild=find(results,"_SG",Integer.toString(original+9));
                assertEquals(Integer.toString(original+9),grandchild.key().values().getFirst().value());
                assertEquals(mapped,grandchild.values().get("CP_P").value());assertEquals("1",grandchild.values().get("CP_LINE").value());
            }
            for(var check:checkpoints){var image=check.newImage();channel.read(check.sql(),check.marker(),image);check.verify(image.values());}
            exchange(channel,"DECLARE n NUMBER; BEGIN SELECT COUNT(*) INTO n FROM "+q("_TC")+" WHERE P_ID=90 AND LINE_NO=77; IF n<>1 THEN RAISE_APPLICATION_ERROR(-20982,'EXISTING_CHILD_CHANGED'); END IF; END;\n/");
            assertOriginalTarget();exchange(channel,"ROLLBACK;");assertOriginalTarget();
        }
    }

    @Test void zeroAffectedUpdateFailsAndRollsBackEarlierNativeChanges()throws Exception {
        prepare();var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(new OracleSession(fixture.connection()),store);
        for(var id:plan.rows().keySet())allocator.allocate(id);
        var artifact=new SqlScriptRenderer(OracleTextRules.read(fixture.connection())).render(plan,store,source);
        var update=plan.rows().entrySet().stream().filter(e->e.getValue().action()==DecisionAction.UPDATE).findFirst().orElseThrow().getKey();
        for(var kind:ClientExecutable.Kind.values()) {
            try(var channel=SqlClientTestSupport.open(kind,directory)) {
                exchange(channel,"UPDATE "+q("_TP")+" SET NOTE='temporary' WHERE ID=90;\nDELETE FROM "+q("_TP")+" WHERE ID=91;");
                var step=artifact.operation(update);var image=step.newImage();
                assertThrows(java.io.IOException.class,()->channel.read(step.sql(),step.marker(),image));
            }
            // Aynı kayda NOWAIT kilidi kapanan istemcinin rollback işleminin bittiğini de doğrular.
            try(var query=fixture.connection().prepareStatement("SELECT ID FROM "+q("_TP")+" FOR UPDATE WAIT 10");var rows=query.executeQuery()){assertTrue(rows.next());}
            assertOriginalTarget();fixture.connection().rollback();
        }
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void runnerCommitsMixedCompositePlanAndRecoversAllMappings(ClientExecutable.Kind kind)throws Exception {
        prepare();var store=new KeyMappingStore(plan);var allocator=new KeyAllocator(new OracleSession(fixture.connection()),store);for(var id:plan.rows().keySet())allocator.allocate(id);
        var artifact=new SqlScriptRenderer(OracleTextRules.read(fixture.connection())).render(plan,store,source);var binding=RunBinding.from(UUID.randomUUID(),plan);var keys=new ArchiveTestKeys();var path=directory.resolve("mixed.odtj");
        try(var guard=LocalRunGuard.acquire(directory.resolve("claims"),binding);var journal=EncryptedRunJournal.create(path,binding,keys.recipient("recipient"),keys.signing("sender"))) {
            var profile=SqlClientTestSupport.profile();CredentialProvider credentials=reference->SqlClientTestSupport.password();var trace=new SqlClientTrace();
            var runner=new SqlClientRunner(profile,credentials,directory,java.time.Duration.ofSeconds(30),trace.factory(client->SqlClientChannel.open(client,profile,credentials,directory,java.time.Duration.ofSeconds(30))));
            var result=runner.run(SqlClientTestSupport.client(kind),artifact,journal,guard);assertEquals(ApplyOutcome.COMMITTED,result.outcome(),result.failureCode()+trace.summary());assertTrue(result.journalRecorded());
        }
        try(var query=fixture.connection().prepareStatement("SELECT g.ID,p.ID,p.NOTE,c.LINE_NO FROM "+q("_TG")+" g JOIN "+q("_TC")+" c ON c.P_ID=g.CP_P AND c.LINE_NO=g.CP_LINE JOIN "+q("_TP")+" p ON p.ID=c.P_ID ORDER BY g.ID");var rows=query.executeQuery()) {
            for(int index=0;index<3;index++){assertTrue(rows.next());assertEquals(10+index,rows.getInt(1));assertEquals(new int[]{90,91,100}[index],rows.getInt(2));assertEquals(List.of("keep","incoming","new").get(index),rows.getString(3));assertEquals(1,rows.getInt(4));}assertFalse(rows.next());
        }
        try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_TC")+" WHERE P_ID=90 AND LINE_NO=77");var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(1,rows.getInt(1));}
        var recovered=new RunRecovery().load(path,keys);assertEquals(9,recovered.fixedMappings().size());assertEquals(9,recovered.mappings().size());assertEquals(RunState.COMMITTED,recovered.state());
        assertEquals(ReconciliationReport.Observation.OBSERVED_AFTER,new Reconciler().inspect(new OracleSession(fixture.connection()),recovered).observation());
    }

    private void prepare()throws Exception {
        fixture=new OracleTestFixture();String parent="ID NUMBER PRIMARY KEY,CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(30 CHAR)";
        fixture.createTable("_SP",parent);fixture.createTableWithImmediateSegments("_TP",parent);fixture.createSequence("_SQ");
        for(String side:List.of("S","T")) {
            fixture.createTableWithImmediateSegments("_"+side+"C","P_ID NUMBER NOT NULL,LINE_NO NUMBER NOT NULL,PRIMARY KEY(P_ID,LINE_NO),FOREIGN KEY(P_ID) REFERENCES "+q("_"+side+"P")+"(ID)");
            fixture.createTableWithImmediateSegments("_"+side+"G","ID NUMBER PRIMARY KEY,CP_P NUMBER NOT NULL,CP_LINE NUMBER NOT NULL,FOREIGN KEY(CP_P,CP_LINE) REFERENCES "+q("_"+side+"C")+"(P_ID,LINE_NO)");
        }
        fixture.execute("INSERT INTO "+q("_SP")+" VALUES(1,'reuse','ignored')");fixture.execute("INSERT INTO "+q("_SP")+" VALUES(2,'update','incoming')");fixture.execute("INSERT INTO "+q("_SP")+" VALUES(3,'new','new')");
        fixture.execute("INSERT INTO "+q("_TP")+" VALUES(90,'reuse','keep')");fixture.execute("INSERT INTO "+q("_TP")+" VALUES(91,'update','old')");fixture.execute("INSERT INTO "+q("_TC")+" VALUES(90,77)");
        for(int id=1;id<=3;id++){fixture.execute("INSERT INTO "+q("_SC")+" VALUES("+id+",1)");fixture.execute("INSERT INTO "+q("_SG")+" VALUES("+(id+9)+","+id+",1)");}
        fixture.connection().commit();for(String suffix:List.of("_SP","_SC","_SG","_TP","_TC","_TG"))fixture.awaitFlashbackReady(suffix);
        var tables=List.of(
            new TableProfile(fixture.table("_SP"),fixture.table("_TP"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(number("ID"),new ColumnRule("CODE",OracleType.VARCHAR2,false,true,false,true),new ColumnRule("NOTE",OracleType.VARCHAR2,true,true,false,false)),List.of("CODE"),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_SQ"))),
            new TableProfile(fixture.table("_SC"),fixture.table("_TC"),new StableKey(KeyKind.PRIMARY_KEY,List.of("P_ID","LINE_NO")),List.of(number("P_ID"),number("LINE_NO")),List.of(),new IdStrategy(IdStrategyType.COMPOSITE,null)),
            new TableProfile(fixture.table("_SG"),fixture.table("_TG"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(number("ID"),number("CP_P"),number("CP_LINE")),List.of(),new IdStrategy(IdStrategyType.PRESERVE,null)));
        var roots=tables.stream().map(t->new RootSelection(t.table(),List.of(new FilterPredicate(t.key().columns().getFirst(),FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.<List<String>>of())).toList();
        var profile=new Profile(1,"sql-composite",tables,roots,List.of(),TransferLimits.defaults());var session=new OracleSession(fixture.connection());var keys=new ArchiveTestKeys();var path=directory.resolve("source.odtp");
        try(var selected=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selected,keys.recipient("recipient"),keys.signing("sender"),path);}
        source=new PackageVerifier().verify(path,keys);var preview=new ConflictScanner().preview(session,source,profile,new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET));var choices=new ArrayList<RowDecision>();
        for(var entry:preview.rows().entrySet()) {
            var id=entry.getKey();var match=entry.getValue().match();
            if(match.status()==MatchResolution.Status.VERIFIED){boolean update=id.key().values().getFirst().value().equals("2");choices.add(new RowDecision(id,update?DecisionAction.UPDATE:DecisionAction.SKIP_REUSE,match.candidates().getFirst().target(),update?Set.of("NOTE"):Set.of(),Set.of()));}
            else choices.add(new RowDecision(id,id.table().equals(fixture.table("_SG"))?DecisionAction.INSERT_PRESERVE:DecisionAction.INSERT_NEW,null,Set.of(),Set.of()));
        }
        plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,choices),profile,source);
    }
    private void assertOriginalTarget()throws Exception {
        try(var query=fixture.connection().prepareStatement("SELECT ID,NOTE FROM "+q("_TP")+" ORDER BY ID");var rows=query.executeQuery()) {
            assertTrue(rows.next());assertEquals(90,rows.getInt(1));assertEquals("keep",rows.getString(2));assertTrue(rows.next());assertEquals(91,rows.getInt(1));assertEquals("old",rows.getString(2));assertFalse(rows.next());
        }
        try(var query=fixture.connection().prepareStatement("SELECT P_ID,LINE_NO FROM "+q("_TC"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(90,rows.getInt(1));assertEquals(77,rows.getInt(2));assertFalse(rows.next());}
        try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_TG"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
    }
    private TargetRow find(Map<SourceRowId,TargetRow> rows,String suffix,String key){return rows.entrySet().stream().filter(e->e.getKey().table().equals(fixture.table(suffix))&&e.getKey().key().values().getFirst().value().equals(key)).findFirst().orElseThrow().getValue();}
    private void exchange(SqlClientChannel channel,String sql)throws Exception {String marker="ODT_"+UUID.randomUUID().toString().replace("-","");channel.exchange(sql+"\nSELECT '"+marker+"' FROM DUAL;\n",marker);}
    private ColumnRule number(String name){return new ColumnRule(name,OracleType.NUMBER,false,true,false,false);}
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
}
