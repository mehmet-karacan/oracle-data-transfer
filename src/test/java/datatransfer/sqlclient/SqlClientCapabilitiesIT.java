package datatransfer.sqlclient;

import datatransfer.archive.*;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.model.*;
import datatransfer.mapping.*;
import datatransfer.codec.*;
import datatransfer.oracle.*;
import datatransfer.selection.SelectionPlanner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer SQL yeteneklerini ve sabit eşlemeli betikleri gerçek Oracle ile sınar.
 * Yetenek kontrolü veri yazmaz. Betik testleri iki gerçek istemcide kendi fixture verisini değiştirip geri alır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class SqlClientCapabilitiesIT {
    @TempDir Path directory;
    private OracleTestFixture fixture;private VerifiedPackage verified;private ExecutionPlan plan;private MetadataSnapshot metadata;
    @AfterEach void close()throws Exception {try{if(verified!=null)verified.close();}finally{if(fixture!=null)fixture.close();}}
    @Test void acceptsPreservableScalarPlanWithoutTargetMutation()throws Exception {setup("preserve");assertTrue(check().supported());assertUntouched();}
    @Test void acceptsPreallocatableSequencePlanWithoutConsumingSequence()throws Exception {setup("sequence");assertTrue(check().supported());assertUntouched();}
    @Test void rejectsNullLobColumnBeforeAnyTargetMutation()throws Exception {setup("lob");rejects("SQLCLIENT_LOB_UNSUPPORTED");assertUntouched();}
    @Test void rejectsIdentityInsertBeforeAnyTargetMutation()throws Exception {setup("identity");rejects("SQLCLIENT_GENERATED_KEY");assertUntouched();}
    @Test void rejectsApprovedKeyChangingTrigger()throws Exception {setup("trigger");rejects("SQLCLIENT_KEY_TRIGGER");assertUntouched();}
    @Test void rejectsEvenPreallocatableDeferrableRowCycle()throws Exception {setup("cycle");rejects("SQLCLIENT_CYCLE_UNSUPPORTED");assertUntouched();}
    @Test void refusesMetadataChangedSinceApprovedPlan()throws Exception {
        setup("sequence");fixture.execute("ALTER TABLE "+q("_T")+" ADD EXTRA NUMBER");
        metadata=new OracleMetadataReader().inspect(new OracleSession(fixture.connection()),plan.profile(),MetadataSide.TARGET);
        rejects("SQLCLIENT_METADATA_CHANGED");assertUntouched();
    }
    @Test void schemaGuardBindsApprovedMetadataAndRejectsNewTargetObjects()throws Exception {
        setup("sequence");var guard=SqlSchemaGuard.capture(new OracleSession(fixture.connection()),plan);executeGuard(guard);assertUntouched();
        fixture.createTrigger("_NEWTR","BEFORE INSERT ON "+q("_T")+" FOR EACH ROW BEGIN NULL; END;");
        assertEquals(20987,assertThrows(java.sql.SQLException.class,()->executeGuard(guard)).getErrorCode());
        assertThrows(PlanValidationException.class,()->SqlSchemaGuard.capture(new OracleSession(fixture.connection()),plan));
    }
    @Test void schemaGuardAcceptsSequenceProgressAndRejectsChangedGenerationSettings()throws Exception {
        setup("sequence");var guard=SqlSchemaGuard.capture(new OracleSession(fixture.connection()),plan);executeGuard(guard);assertUntouched();
        try(var query=fixture.connection().prepareStatement("SELECT "+q("_SQ")+".NEXTVAL FROM DUAL");var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(100,rows.getInt(1));}
        executeGuard(guard);
        fixture.execute("ALTER SEQUENCE "+q("_SQ")+" INCREMENT BY 2");
        assertEquals(20988,assertThrows(java.sql.SQLException.class,()->executeGuard(guard)).getErrorCode());
        assertThrows(PlanValidationException.class,()->SqlSchemaGuard.capture(new OracleSession(fixture.connection()),plan));
    }
    @Test void schemaGuardRejectsAnIncomingForeignKeyAddedAfterCapture()throws Exception {
        setup("preserve");var guard=SqlSchemaGuard.capture(new OracleSession(fixture.connection()),plan);executeGuard(guard);
        fixture.createTable("_EXTERNAL","ID NUMBER PRIMARY KEY,P_ID NUMBER REFERENCES "+q("_T")+"(ID)");
        assertEquals(20987,assertThrows(java.sql.SQLException.class,()->executeGuard(guard)).getErrorCode());
        assertThrows(IllegalArgumentException.class,()->SqlSchemaGuard.capture(new OracleSession(fixture.connection()),plan));
    }
    @Test void schemaGuardChecksVisibleCrossOwnerPrivilegesWithoutWritingToTheObject()throws Exception {
        fixture=new OracleTestFixture();var session=new OracleSession(fixture.connection());
        var table=new OracleMetadataReader().inspectTable(session,new TableId("SYS","DUAL")).orElseThrow();
        String script=SqlSchemaGuard.privileges(table);fixture.execute(script.substring(0,script.length()-2));
        var changed=new HashSet<>(table.privileges());changed.add("ODT_TEST_PRIVILEGE");
        var wrong=new TableMetadata(table.table(),table.temporary(),table.columns(),table.constraints(),table.indexes(),table.triggers(),table.selectable(),table.policiesVisible(),table.enabledPolicies(),changed);
        String rejected=SqlSchemaGuard.privileges(wrong);
        assertEquals(20989,assertThrows(java.sql.SQLException.class,()->fixture.execute(rejected.substring(0,rejected.length()-2))).getErrorCode());
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void schemaGuardRunsInTheRealSerializableNativeSession(ClientExecutable.Kind kind)throws Exception {
        setup("sequence");var guard=SqlSchemaGuard.capture(new OracleSession(fixture.connection()),plan);
        var writer=new java.io.StringWriter();guard.writeTo(writer);
        try(var channel=SqlClientTestSupport.open(kind,directory)) {
            String marker="ODT_"+UUID.randomUUID().toString().replace("-","");String ready="SELECT '"+marker+"' FROM DUAL;\n";
            channel.exchange("SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;\nINSERT INTO "+q("_T")+"(ID,P_ID,NOTE) VALUES(42,NULL,'pending');\n"+ready,marker);
            fixture.execute("UPDATE "+q("_S")+" SET NOTE='source-later' WHERE ID=1");fixture.connection().commit();
            channel.exchange(writer+"DECLARE n PLS_INTEGER; v VARCHAR2(30); BEGIN\nSELECT COUNT(*) INTO n FROM "+q("_T")+" WHERE ID=42;\n"
                +"SELECT NOTE INTO v FROM "+q("_S")+" WHERE ID=1;\nIF n<>1 OR v<>'source' THEN RAISE_APPLICATION_ERROR(-20991,'ODT_PARENT_TRANSACTION_CHANGED'); END IF;\nEND;\n/\n"+ready,marker);assertUntouched();
            try(var query=fixture.connection().prepareStatement("SELECT LAST_NUMBER FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER=? AND SEQUENCE_NAME=?")) {
                query.setString(1,fixture.owner);query.setString(2,fixture.table("_SQ").name());try(var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(100,rows.getInt(1));}
            }
            fixture.execute("ALTER SEQUENCE "+q("_SQ")+" INCREMENT BY 2");
            var error=assertThrows(java.io.IOException.class,()->channel.exchange(writer+ready,marker));assertTrue(error.getMessage().contains("ORA-20988"));
        }
        assertUntouched();
    }
    private void executeGuard(SqlSchemaGuard guard)throws Exception {
        var writer=new java.io.StringWriter();guard.writeTo(writer);
        for(String block:writer.toString().split("(?m)^/\\n"))if(!block.isBlank())fixture.execute(block.strip());
    }
    @Test void fixedMappingSnapshotIsIsolatedAndRejectsWrites()throws Exception {
        setup("sequence");var store=new KeyMappingStore(plan);var session=new OracleSession(fixture.connection());var id=plan.rows().keySet().iterator().next();
        new KeyAllocator(session,store).allocate(id);var fixed=store.readOnlySnapshot();
        var row=new ReferenceRewriter().rewrite(verified.readRow(id),store);store.record(row.mapping(plan.packageId(),MappingState.ALLOCATED));
        assertTrue(fixed.mapping(id).isEmpty());assertEquals(row,new ReferenceRewriter().rewrite(verified.readRow(id),fixed));
        assertThrows(IllegalStateException.class,()->fixed.record(row.mapping(plan.packageId(),MappingState.ALLOCATED)));
    }
    @Test void frozenMappingCannotConsumeAnotherSequenceValue()throws Exception {
        setup("cycle");var store=new KeyMappingStore(plan);var session=new OracleSession(fixture.connection());var ids=new ArrayList<>(plan.rows().keySet());
        new KeyAllocator(session,store).allocate(ids.get(0));var fixed=store.readOnlySnapshot();
        assertThrows(IllegalStateException.class,()->new KeyAllocator(session,fixed).allocate(ids.get(1)));
        assertTrue(fixed.allocation(ids.get(1)).isEmpty());
        try(var query=fixture.connection().prepareStatement("SELECT "+q("_SQ")+".CURRVAL FROM DUAL");var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(100,rows.getInt(1));}
    }
    @Test void rendererRequiresAllMappingsBeforeProducingAnArtifact()throws Exception {
        setup("sequence");var renderer=new SqlScriptRenderer(OracleTextRules.read(fixture.connection()));
        assertThrows(IllegalStateException.class,()->renderer.render(plan,new KeyMappingStore(plan),verified));assertUntouched();
    }
    @Test void uniquePrecheckSeesUncommittedRowsInTheNativeSession()throws Exception {
        setup("sequence");var store=new KeyMappingStore(plan);var id=plan.rows().keySet().iterator().next();new KeyAllocator(new OracleSession(fixture.connection()),store).allocate(id);
        var artifact=new SqlScriptRenderer(OracleTextRules.read(fixture.connection())).render(plan,store,verified);
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            String inserted="ODT_"+UUID.randomUUID().toString().replace("-","");channel.exchange("INSERT INTO "+q("_T")+"(ID,NOTE) VALUES(100,'uncommitted');\nSELECT '"+inserted+"' FROM DUAL;\n",inserted);
            try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
            String checked="ODT_"+UUID.randomUUID().toString().replace("-","");String sql=artifact.checkKeys(artifact.expected(id))+"SELECT '"+checked+"' FROM DUAL;\n";
            assertThrows(java.io.IOException.class,()->channel.exchange(sql,checked));
        }
        try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
    }
    @Test void renderedOperationUsesFixedIdAndDoesNotCommitInEitherClient()throws Exception {
        setup("sequence");var store=new KeyMappingStore(plan);var id=plan.rows().keySet().iterator().next();
        new KeyAllocator(new OracleSession(fixture.connection()),store).allocate(id);
        var artifact=new SqlScriptRenderer(OracleTextRules.read(fixture.connection())).render(plan,store,verified);
        assertEquals(plan.hash(),artifact.planHash());assertEquals(List.of(id),artifact.operations());
        var allocated=new ReferenceRewriter().rewrite(verified.readRow(id),store);store.record(allocated.mapping(plan.packageId(),MappingState.ALLOCATED));
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            var step=artifact.operation(id);var image=step.newImage();
            channel.read(step.sql(),step.marker(),image);var actual=step.verify(image.values());
            assertEquals("100",actual.key().values().getFirst().value());assertEquals("source",actual.values().get("NOTE").value());
            var changed=new HashMap<>(image.values());changed.put("NOTE",new EncodedValue(OracleType.VARCHAR2,"changed",null));
            assertThrows(IllegalArgumentException.class,()->step.verify(changed));
            try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
            String marker="ODT_"+UUID.randomUUID().toString().replace("-","");channel.exchange("ROLLBACK;\nSELECT '"+marker+"' FROM DUAL;\n",marker);
        }
    }
    @ParameterizedTest @ValueSource(strings={"update","reuse"})
    void existingDecisionLocksItsPreimageAndVerifiesItsResult(String mode)throws Exception {
        setup(mode);var store=new KeyMappingStore(plan);var id=plan.rows().keySet().iterator().next();new KeyAllocator(new OracleSession(fixture.connection()),store).allocate(id);
        var artifact=new SqlScriptRenderer(OracleTextRules.read(fixture.connection())).render(plan,store,verified);
        assertEquals(List.of(id),artifact.preflightOrder());
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            var before=artifact.preflight(id);var image=before.newImage();channel.read(before.sql(),before.marker(),image);before.verify(image.values());
            try(var query=fixture.connection().prepareStatement("SELECT ID FROM "+q("_T")+" FOR UPDATE NOWAIT")){var error=assertThrows(java.sql.SQLException.class,query::executeQuery);assertEquals(54,error.getErrorCode());}
            var step=artifact.operation(id);var after=step.newImage();channel.read(step.sql(),step.marker(),after);var result=step.verify(after.values());
            assertEquals(mode.equals("update")?"source":"before",result.values().get("NOTE").value());
            try(var query=fixture.connection().prepareStatement("SELECT NOTE FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("before",rows.getString(1));}
            String marker="ODT_"+UUID.randomUUID().toString().replace("-","");channel.exchange("ROLLBACK;\nSELECT '"+marker+"' FROM DUAL;\n",marker);
        }
    }
    @Test void changedPreimageIsRejectedBeforeOperatorCanApplyTheStep()throws Exception {
        setup("update");var store=new KeyMappingStore(plan);var id=plan.rows().keySet().iterator().next();new KeyAllocator(new OracleSession(fixture.connection()),store).allocate(id);
        var artifact=new SqlScriptRenderer(OracleTextRules.read(fixture.connection())).render(plan,store,verified);
        fixture.execute("UPDATE "+q("_T")+" SET NOTE='concurrent' WHERE ID=1");fixture.connection().commit();
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            var before=artifact.preflight(id);var image=before.newImage();channel.read(before.sql(),before.marker(),image);
            assertThrows(IllegalArgumentException.class,()->before.verify(image.values()));
        }
        try(var query=fixture.connection().prepareStatement("SELECT NOTE FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("concurrent",rows.getString(1));}
    }
    @Test void capturesGeneratedScalarAuditWithoutChangingFixedKey()throws Exception {
        setup("audit");var store=new KeyMappingStore(plan);var id=plan.rows().keySet().iterator().next();new KeyAllocator(new OracleSession(fixture.connection()),store).allocate(id);
        var artifact=new SqlScriptRenderer(OracleTextRules.read(fixture.connection())).render(plan,store,verified);TargetRow last=null;
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            var step=artifact.operation(id);var image=step.newImage();channel.read(step.sql(),step.marker(),image);last=step.verify(image.values());
            assertEquals("100",last.key().values().getFirst().value());assertEquals("7",last.values().get("AUDIT_VALUE").value());assertTrue(last.pendingColumns().isEmpty());
            String marker="ODT_"+UUID.randomUUID().toString().replace("-","");channel.exchange("ROLLBACK;\nSELECT '"+marker+"' FROM DUAL;\n",marker);
        }
        store.record(last.mapping(plan.packageId(),MappingState.WRITTEN));
        assertThrows(IllegalStateException.class,()->new SqlScriptRenderer(OracleTextRules.read(fixture.connection())).render(plan,store,verified));
    }
    @Test void updateAuditIsCapturedOnceAndLaterChangesFailFinalVerification()throws Exception {
        setup("updateAudit");var store=new KeyMappingStore(plan);var id=plan.rows().keySet().iterator().next();new KeyAllocator(new OracleSession(fixture.connection()),store).allocate(id);
        var artifact=new SqlScriptRenderer(OracleTextRules.read(fixture.connection())).render(plan,store,verified);
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            var before=artifact.preflight(id);var image=before.newImage();channel.read(before.sql(),before.marker(),image);before.verify(image.values());
            var step=artifact.operation(id);var after=step.newImage();channel.read(step.sql(),step.marker(),after);var actual=step.verify(after.values());
            assertEquals("8",actual.values().get("AUDIT_VALUE").value());assertEquals("source",actual.values().get("NOTE").value());
            var checkpoint=step.checkpoint(after.values());var unchanged=checkpoint.newImage();channel.read(checkpoint.sql(),checkpoint.marker(),unchanged);checkpoint.verify(unchanged.values());
            String marker="ODT_"+UUID.randomUUID().toString().replace("-","");channel.exchange("UPDATE "+q("_T")+" SET NOTE=NOTE WHERE ID=1;\nSELECT '"+marker+"' FROM DUAL;\n",marker);
            var changed=checkpoint.newImage();channel.read(checkpoint.sql(),checkpoint.marker(),changed);
            assertEquals("9",changed.values().get("AUDIT_VALUE").value());assertThrows(IllegalArgumentException.class,()->checkpoint.verify(changed.values()));
            String rolled="ODT_"+UUID.randomUUID().toString().replace("-","");channel.exchange("ROLLBACK;\nSELECT '"+rolled+"' FROM DUAL;\n",rolled);
        }
        try(var query=fixture.connection().prepareStatement("SELECT NOTE,AUDIT_VALUE FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("before",rows.getString(1));assertEquals(7,rows.getInt(2));}
    }
    @ParameterizedTest @ValueSource(strings={"add","drop","disable","relax"})
    void schemaGuardRejectsCheckChangesBetweenApprovalAndCapture(String change)throws Exception {
        setup("check");var session=new OracleSession(fixture.connection());String constraint=OracleIdentifier.quote(fixture.prefix+"_CK");
        executeGuard(SqlSchemaGuard.capture(session,plan));
        switch(change) {
            case "add"->fixture.execute("ALTER TABLE "+q("_T")+" ADD CONSTRAINT "+OracleIdentifier.quote(fixture.prefix+"_CK2")+" CHECK (NOTE<>'other')");
            case "drop"->fixture.execute("ALTER TABLE "+q("_T")+" DROP CONSTRAINT "+constraint);
            case "disable"->fixture.execute("ALTER TABLE "+q("_T")+" DISABLE CONSTRAINT "+constraint);
            case "relax"->{fixture.execute("ALTER TABLE "+q("_T")+" DROP CONSTRAINT "+constraint);fixture.execute("ALTER TABLE "+q("_T")+" ADD CONSTRAINT "+constraint+" CHECK (NOTE<>'less-restrictive')");}
            default->throw new AssertionError();
        }
        assertThrows(PlanValidationException.class,()->SqlSchemaGuard.capture(session,plan));assertUntouched();
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void standaloneScriptPreservesGeneratedAuditAndRequiresAnExplicitOperatorCommit(ClientExecutable.Kind kind)throws Exception {
        setup("updateAudit");var session=new OracleSession(fixture.connection());var store=new KeyMappingStore(plan);
        for(var id:plan.rows().keySet())new KeyAllocator(session,store).allocate(id);
        var text=OracleTextRules.read(fixture.connection());var artifact=new SqlScriptRenderer(text).render(plan,store,verified);var guard=SqlSchemaGuard.capture(session,plan);
        var writer=new java.io.StringWriter();new StandaloneSqlRenderer(text).writeTo(artifact,guard,writer);
        try(var channel=SqlClientTestSupport.open(kind,directory)) {
            String marker="ODT_"+UUID.randomUUID().toString().replace("-","");
            channel.exchange(writer+"DECLARE v VARCHAR2(30); n NUMBER; BEGIN SELECT NOTE,AUDIT_VALUE INTO v,n FROM "+q("_T")+" WHERE ID=1; IF v<>'source' OR n<>8 THEN RAISE_APPLICATION_ERROR(-20991,'ODT_SCRIPT_RESULT'); END IF; END;\n/\nSELECT '"+marker+"' FROM DUAL;\n",marker);
            try(var query=fixture.connection().prepareStatement("SELECT NOTE,AUDIT_VALUE FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("before",rows.getString(1));assertEquals(7,rows.getInt(2));}
            channel.exchange("COMMIT;\nSELECT '"+marker+"' FROM DUAL;\n",marker);
        }
        try(var query=fixture.connection().prepareStatement("SELECT NOTE,AUDIT_VALUE FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("source",rows.getString(1));assertEquals(8,rows.getInt(2));}
    }
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void standaloneScriptRejectsChangedPreimageBeforeUpdating(ClientExecutable.Kind kind)throws Exception {
        setup("update");var session=new OracleSession(fixture.connection());var store=new KeyMappingStore(plan);
        for(var id:plan.rows().keySet())new KeyAllocator(session,store).allocate(id);
        var text=OracleTextRules.read(fixture.connection());var artifact=new SqlScriptRenderer(text).render(plan,store,verified);var guard=SqlSchemaGuard.capture(session,plan);
        var writer=new java.io.StringWriter();new StandaloneSqlRenderer(text).writeTo(artifact,guard,writer);
        fixture.execute("UPDATE "+q("_T")+" SET NOTE='concurrent'");fixture.connection().commit();
        try(var channel=SqlClientTestSupport.open(kind,directory)) {
            String marker="ODT_"+UUID.randomUUID().toString().replace("-","");
            // Erken EXIT sırasında bütün dosyayı pipe'a yazmak önce INPUT_IO verebilir. Aynı üretilmiş blokları sırayla göndererek Oracle kodunu gözleriz.
            var failure=assertThrows(java.io.IOException.class,()->{
                for(String block:writer.toString().split("(?m)^/\\n"))if(!block.isBlank())channel.exchange(block+"\n/\nSELECT '"+marker+"' FROM DUAL;\n",marker);
            });assertTrue(failure.getMessage().contains("ORA-20985"),failure.getMessage());
        }
        try(var query=fixture.connection().prepareStatement("SELECT NOTE FROM "+q("_T"));var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("concurrent",rows.getString(1));assertFalse(rows.next());}
    }
    private CapabilityReport check()throws Exception{return new SqlClientCapabilities().check(plan,metadata);}
    private void rejects(String code)throws Exception {var report=check();assertFalse(report.supported());assertTrue(report.issues().stream().anyMatch(i->i.code().equals(code)),()->report.issues().toString());}
    private void assertUntouched()throws Exception {
        try(var statement=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+q("_T"));var row=statement.executeQuery()){assertTrue(row.next());assertEquals(0,row.getInt(1));}
        try(var statement=fixture.connection().prepareStatement("SELECT "+q("_SQ")+".CURRVAL FROM DUAL")) {
            var error=assertThrows(java.sql.SQLException.class,statement::executeQuery);assertEquals(8002,error.getErrorCode());
        }
    }
    private void setup(String mode)throws Exception {
        fixture=new OracleTestFixture();var session=new OracleSession(fixture.connection());fixture.createSequence("_SQ");
        boolean lob=mode.equals("lob"),identity=mode.equals("identity"),trigger=mode.equals("trigger"),cycle=mode.equals("cycle"),updateAudit=mode.equals("updateAudit"),audit=mode.equals("audit")||updateAudit,existing=mode.equals("update")||mode.equals("reuse")||updateAudit;
        String tail=",P_ID NUMBER,NOTE VARCHAR2(30 CHAR)"+(lob?",B BLOB":"")+(existing?",CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE":"");
        fixture.createTable("_S","ID NUMBER PRIMARY KEY"+tail+(audit?",AUDIT_VALUE NUMBER NOT NULL":"")+",FOREIGN KEY(P_ID) REFERENCES "+q("_S")+"(ID) DEFERRABLE INITIALLY DEFERRED");
        fixture.createTableWithImmediateSegments("_T","ID NUMBER "+(identity?"GENERATED ALWAYS AS IDENTITY ":"")+"PRIMARY KEY"+tail+(audit?",AUDIT_VALUE NUMBER DEFAULT 7 NOT NULL":"")+",FOREIGN KEY(P_ID) REFERENCES "+q("_T")+"(ID) DEFERRABLE INITIALLY IMMEDIATE");
        if(mode.equals("check"))fixture.execute("ALTER TABLE "+q("_T")+" ADD CONSTRAINT "+OracleIdentifier.quote(fixture.prefix+"_CK")+" CHECK (NOTE<>'blocked')");
        if(trigger)fixture.createTrigger("_TR","BEFORE INSERT ON "+q("_T")+" FOR EACH ROW BEGIN :NEW.ID := "+q("_SQ")+".NEXTVAL; END;");
        if(updateAudit)fixture.createTrigger("_TR","BEFORE UPDATE ON "+q("_T")+" FOR EACH ROW BEGIN :NEW.AUDIT_VALUE := :OLD.AUDIT_VALUE + 1; END;");
        fixture.execute("INSERT INTO "+q("_S")+" (ID,P_ID,NOTE"+(audit?",AUDIT_VALUE":"")+(existing?",CODE":"")+") VALUES(1,"+(cycle?"2":"NULL")+",'source'"+(audit?",99":"")+(existing?",'same'":"")+")");
        if(existing)fixture.execute("INSERT INTO "+q("_T")+"(ID,P_ID,NOTE,CODE) VALUES(1,NULL,'before','same')");
        if(cycle)fixture.execute("INSERT INTO "+q("_S")+" (ID,P_ID,NOTE) VALUES(2,1,'child')");
        fixture.connection().commit();fixture.awaitFlashbackReady("_S");fixture.awaitFlashbackReady("_T");
        var columns=new ArrayList<>(List.of(OracleTestFixture.column("ID",OracleType.NUMBER,false,false),OracleTestFixture.column("P_ID",OracleType.NUMBER,true,false),OracleTestFixture.column("NOTE",OracleType.VARCHAR2,true,false)));
        if(lob)columns.add(OracleTestFixture.column("B",OracleType.BLOB,true,false));
        if(existing)columns.add(OracleTestFixture.column("CODE",OracleType.VARCHAR2,false,true));
        if(audit)columns.add(new ColumnRule("AUDIT_VALUE",OracleType.NUMBER,false,true,false,false,null,!updateAudit,updateAudit));
        var strategy=mode.equals("preserve")?new IdStrategy(IdStrategyType.PRESERVE,null):identity||trigger?new IdStrategy(IdStrategyType.IDENTITY_OR_TRIGGER,null):new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_SQ"));
        var table=new TableProfile(fixture.table("_S"),fixture.table("_T"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),columns,existing?List.of("CODE"):List.of(),strategy);
        var profile=new Profile(1,"sqlclient-capabilities",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())),List.of(),TransferLimits.defaults());
        var keys=new ArchiveTestKeys();var path=directory.resolve("source.odtp");
        try(var selected=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selected,keys.recipient("recipient"),keys.signing("sender"),path);}
        verified=new PackageVerifier().verify(path,keys);metadata=new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET);
        var approved=new HashSet<String>();metadata.tables().values().forEach(t->t.triggers().forEach(tg->approved.add(tg.bodyHash())));
        var preview=new ConflictScanner().preview(session,verified,profile,metadata,approved);
        var action=mode.equals("preserve")?DecisionAction.INSERT_PRESERVE:DecisionAction.INSERT_NEW;
        var choices=preview.rows().keySet().stream().map(id->existing?new RowDecision(id,mode.equals("reuse")?DecisionAction.SKIP_REUSE:DecisionAction.UPDATE,preview.rows().get(id).match().candidates().getFirst().target(),mode.equals("reuse")?Set.of():Set.of("NOTE"),Set.of()):new RowDecision(id,action,null,Set.of(),Set.of())).toList();
        try {plan=new DecisionPlanner().build(preview,DecisionSet.bind(preview,1,choices),profile,verified);}
        catch(PlanValidationException error){throw new AssertionError(error.issues().stream().map(i->i.code()).toList().toString(),error);}
    }
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
}
