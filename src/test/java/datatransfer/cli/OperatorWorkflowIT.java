package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.archive.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import java.io.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer komutlarını gerçek izole Oracle tablosu ve geçici PKCS12 anahtarlarıyla çalıştırır.
 * Seçim, şifreli dosya, doğrulama ve çıktı gizliliğini sınar. İş tablolarına yazmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperatorWorkflowIT {
    @TempDir static Path directory;
    private OracleTestFixture fixture;
    private Path config,profile,store,operatorStore;
    private final String keyPassword=UUID.randomUUID().toString();
    private final String rowSecret="operator-row-secret-Çağrı";
    private final Map<String,String> environment=new HashMap<>();
    private final ObjectMapper json=new ObjectMapper();

    @BeforeAll void prepare()throws Exception {
        fixture=new OracleTestFixture();fixture.createTable("_CLI","ID NUMBER PRIMARY KEY,NOTE VARCHAR2(200 CHAR)");
        try(var insert=fixture.connection().prepareStatement("INSERT INTO "+fixture.qualified(fixture.table("_CLI"))+" VALUES(?,?)")) {
            for(int id:List.of(1,2)){insert.setInt(1,id);insert.setString(2,rowSecret);insert.executeUpdate();}
        }
        fixture.connection().commit();fixture.awaitFlashbackReady("_CLI");
        var table=fixture.profileTable("_CLI",List.of("ID"),List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,true),new ColumnRule("NOTE",OracleType.VARCHAR2,true,true,false,false)));
        var selection=new Profile(1,"operator-test",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"1")))),List.of())),List.of(),TransferLimits.defaults());
        profile=directory.resolve("selection.json");json.writeValue(profile.toFile(),selection);
        store=directory.resolve("package.p12");createKeys(store,"recipient","sender");
        operatorStore=directory.resolve("operator.p12");createKeys(operatorStore,"operator","operator-signer");
        var local=new Properties();try(var input=Files.newBufferedReader(Path.of(".local/credentials.env"))){local.load(input);}
        var connection=new ConnectionProfile(local.getProperty("ORACLE_HOST"),Integer.parseInt(local.getProperty("ORACLE_PORT")),local.getProperty("ORACLE_SERVICE_NAME"),local.getProperty("ORACLE_USER"),"database",OracleTransport.TCP);
        environment.put("ODT_TEST_DATABASE_PASSWORD",local.getProperty("ORACLE_PASSWORD"));environment.put("ODT_TEST_KEY_PASSWORD",keyPassword);local.clear();
        var settings=new OperatorConfig.KeyStoreSettings(store,"keys","recipient","sender");
        var operator=new OperatorConfig(1,directory.resolve("workspace"),connection,connection,settings,
            new OperatorConfig.KeyStoreSettings(operatorStore,"operator-keys","operator","operator-signer"),Map.of("database","ODT_TEST_DATABASE_PASSWORD","keys","ODT_TEST_KEY_PASSWORD","operator-keys","ODT_TEST_KEY_PASSWORD"));
        var document=(com.fasterxml.jackson.databind.node.ObjectNode)json.valueToTree(operator);
        document.put("workspace",operator.workspace().toString());
        ((com.fasterxml.jackson.databind.node.ObjectNode)document.get("packageKeys")).put("path",store.toString());
        ((com.fasterxml.jackson.databind.node.ObjectNode)document.get("operatorKeys")).put("path",operator.operatorKeys().path().toString());
        config=directory.resolve("operator.json");json.writeValue(config.toFile(),document);
        assertEquals(directory.resolve("workspace"),new OperatorConfigLoader().read(config).workspace());
    }
    @AfterAll void close()throws Exception {environment.clear();if(fixture!=null)fixture.close();}

    @Test void inspectsExportsAndVerifiesOnlySelectedRowsWithoutSensitiveOutput()throws Exception {
        var inspect=run(environment,"inspect","--config",config.toString(),"--profile",profile.toString(),"--side","source");
        assertEquals(0,inspect.code());var report=json.readTree(inspect.output());assertEquals(1,report.get("tables").size());assertEquals(2,report.at("/tables/0/columns").size());assertEquals("P",report.at("/tables/0/constraints/0/type").asText());
        Path archive=directory.resolve("selected.odtp");var exported=run(environment,"export","--config",config.toString(),"--profile",profile.toString(),"--output",archive.toString());
        assertEquals(0,exported.code());assertEquals(1,json.readTree(exported.output()).get("rowCount").asLong());
        try(var keys=new Pkcs12KeyProvider(store,keyPassword.toCharArray());var verified=new PackageVerifier().verify(archive,keys)) {
            assertEquals(1,verified.rowIds().size());var row=verified.readRow(verified.rowIds().iterator().next());assertEquals("1",row.values().get("ID").value());assertEquals(rowSecret,row.values().get("NOTE").value());
        }
        var verified=run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"verify","--config",config.toString(),"--package",archive.toString());
        assertEquals(0,verified.code());assertEquals(1,json.readTree(verified.output()).get("rowCount").asLong());
        assertEquals(json.readTree(exported.output()).get("sha256"),json.readTree(verified.output()).get("sha256"));
        assertTrue(inspect.error().isEmpty());assertTrue(exported.error().isEmpty());assertTrue(verified.error().isEmpty());
    }

    @Test void rejectsCorruptedPackageAndPreservesExistingOutput()throws Exception {
        Path archive=directory.resolve("corruption.odtp");assertEquals(0,run(environment,"export","--config",config.toString(),"--profile",profile.toString(),"--output",archive.toString()).code());
        byte[] original=Files.readAllBytes(archive);byte[] changed=original.clone();changed[changed.length/2]^=1;Files.write(archive,changed);
        var invalid=run(environment,"verify","--config",config.toString(),"--package",archive.toString());assertEquals(2,invalid.code());assertTrue(invalid.output().isEmpty());
        var overwrite=run(environment,"export","--config",config.toString(),"--profile",profile.toString(),"--output",archive.toString());assertEquals(3,overwrite.code());assertArrayEquals(changed,Files.readAllBytes(archive));
        try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT COUNT(*) FROM "+fixture.qualified(fixture.table("_CLI")))){assertTrue(rows.next());assertEquals(2,rows.getInt(1));}
    }

    @Test void preservesEncryptedPreviewAndReportsOriginalSnapshotWithoutDatabaseAccess()throws Exception {
        Path archive=directory.resolve("preview-source.odtp"),preview=directory.resolve("preview.odto");
        assertEquals(0,run(environment,"export","--config",config.toString(),"--profile",profile.toString(),"--output",archive.toString()).code());
        var created=run(environment,"preview","--config",config.toString(),"--package",archive.toString(),"--output",preview.toString());
        assertEquals(0,created.code());var summary=json.readTree(created.output());assertEquals(1,summary.get("rowCount").asInt());
        assertFalse(new String(Files.readAllBytes(preview),java.nio.charset.StandardCharsets.ISO_8859_1).contains("operator-row-secret"));
        try(var keys=new Pkcs12KeyProvider(operatorStore,keyPassword.toCharArray());var document=new OperatorDocumentStore().open(preview,OperatorDocumentStore.Kind.PREVIEW,keys,1024*1024);var input=document.openStream()) {
            var stored=new datatransfer.conflict.PreviewCodec().read(input,1024*1024);
            assertEquals(summary.get("targetScn").asLong(),stored.targetScn());assertEquals(rowSecret,stored.rows().values().iterator().next().match().candidates().getFirst().preimage().get("NOTE").value());
        }
        fixture.execute("UPDATE "+fixture.qualified(fixture.table("_CLI"))+" SET NOTE='late-target-secret' WHERE ID=1");fixture.connection().commit();
        try {
            var report=run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"report","--config",config.toString(),"--preview",preview.toString());assertEquals(0,report.code());
            var rendered=json.readTree(report.output());assertEquals(summary.get("previewHash"),rendered.get("previewHash"));assertEquals(summary.get("targetScn"),rendered.get("targetScn"));
            assertEquals(1,rendered.at("/rows/0/rowNumber").asInt());assertEquals("UNVERIFIED",rendered.at("/rows/0/status").asText());
            assertEquals(1,rendered.at("/rows/0/candidates/0/candidateNumber").asInt());assertEquals("ID",rendered.at("/rows/0/candidates/0/keyColumns/0").asText());
            assertFalse(report.output().contains("late-target-secret"));assertFalse(rendered.at("/rows/0/candidates/0").has("values"));
        }finally{try(var update=fixture.connection().prepareStatement("UPDATE "+fixture.qualified(fixture.table("_CLI"))+" SET NOTE=? WHERE ID=1")){update.setString(1,rowSecret);update.executeUpdate();}fixture.connection().commit();}
        byte[] corrupt=Files.readAllBytes(preview);corrupt[corrupt.length-21]^=1;Files.write(preview,corrupt);
        assertEquals(2,run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"report","--config",config.toString(),"--preview",preview.toString()).code());
    }

    @Test void refusesPackageKeysAsOperatorKeysBeforeConnectingOrCreatingPreview()throws Exception {
        Path archive=directory.resolve("shared-keys-source.odtp"),output=directory.resolve("refused.odto");
        assertEquals(0,run(environment,"export","--config",config.toString(),"--profile",profile.toString(),"--output",archive.toString()).code());
        var altered=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(config.toFile());altered.set("operatorKeys",altered.get("packageKeys"));
        Path same=directory.resolve("shared-keys.json");json.writeValue(same.toFile(),altered);
        assertEquals(2,run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"preview","--config",same.toString(),"--package",archive.toString(),"--output",output.toString()).code());assertFalse(Files.exists(output));
    }

    @Test void buildsEncryptedPlanOnlyFromCompleteBoundAndValidOperatorChoices()throws Exception {
        var original=new datatransfer.profile.ProfileLoader().read(profile);var table=original.tables().getFirst();
        var business=new TableProfile(table.table(),table.target(),table.key(),table.columns(),List.of("ID"),table.idStrategy());
        var selected=new Profile(1,"operator-business",List.of(business),original.roots(),original.relations(),original.limits());
        Path businessProfile=directory.resolve("business-profile.json");json.writeValue(businessProfile.toFile(),selected);
        Path archive=directory.resolve("decision-source.odtp"),preview=directory.resolve("decision-preview.odto"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("approved-plan.odto");
        assertEquals(0,run(environment,"export","--config",config.toString(),"--profile",businessProfile.toString(),"--output",archive.toString()).code());
        var created=run(environment,"preview","--config",config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,created.code());
        String hash=json.readTree(created.output()).get("previewHash").asText();
        String header="{\"formatVersion\":1,\"revision\":1,\"previewHash\":\""+hash+"\"}\n";
        String row="{\"rowNumber\":1,\"action\":\"UPDATE\",\"candidateNumber\":1,\"updateColumns\":[\"NOTE\"],\"nullOverwriteColumns\":[]}\n";
        Files.writeString(choices,header+row);
        var result=run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"decide","--config",config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());
        assertEquals(0,result.code());String planHash=json.readTree(result.output()).get("planHash").asText();assertTrue(planHash.matches("[0-9a-f]{64}"));
        try(var operatorKeys=new Pkcs12KeyProvider(operatorStore,keyPassword.toCharArray());var packageKeys=new Pkcs12KeyProvider(store,keyPassword.toCharArray());
                var document=new OperatorDocumentStore().open(plan,OperatorDocumentStore.Kind.PLAN,operatorKeys,1024*1024);var input=document.openStream();var source=new PackageVerifier().verify(archive,packageKeys)) {
            var stored=new datatransfer.decision.PlanDocumentCodec().read(input,1024*1024);
            var rebuilt=new datatransfer.decision.DecisionPlanner().build(stored.preview(),stored.decisions(),source.manifest().profile(),source);
            assertEquals(planHash,rebuilt.hash());assertEquals(Set.of("NOTE"),rebuilt.decisions().rows().getFirst().updateColumns());assertEquals(datatransfer.decision.DecisionAction.UPDATE,rebuilt.decisions().rows().getFirst().action());
        }
        for(String invalid:List.of(header,header.replace(hash,"0".repeat(64))+row,header+row.replace("NOTE","ID"),
                header+row.replace("\"UPDATE\"","\"INSERT_NEW\"").replace("\"candidateNumber\":1","\"candidateNumber\":null").replace("[\"NOTE\"]","[]"))) {
            Files.writeString(choices,invalid);Path refused=directory.resolve(UUID.randomUUID()+".odto");
            assertEquals(2,run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"decide","--config",config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",refused.toString()).code());assertFalse(Files.exists(refused));
        }
    }

    @Test void appliesConfirmedPlanToSeparateTargetAndKeepsDurableReplayClaim()throws Exception {
        fixture.createTable("_CLIT","ID NUMBER PRIMARY KEY,NOTE VARCHAR2(200 CHAR)");
        fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_CLIT"))+" VALUES(1,'before-apply')");fixture.connection().commit();fixture.awaitFlashbackReady("_CLIT");
        var original=new datatransfer.profile.ProfileLoader().read(profile);var table=original.tables().getFirst();
        var target=new TableProfile(table.table(),fixture.table("_CLIT"),table.key(),table.columns(),List.of("ID"),table.idStrategy());
        Path selected=directory.resolve("apply-profile.json"),archive=directory.resolve("apply.odtp"),preview=directory.resolve("apply-preview.odto"),choices=directory.resolve("apply-choices.ndjson"),plan=directory.resolve("apply-plan.odto");
        json.writeValue(selected.toFile(),new Profile(1,"operator-apply",List.of(target),original.roots(),original.relations(),original.limits()));
        assertEquals(0,run(environment,"export","--config",config.toString(),"--profile",selected.toString(),"--output",archive.toString()).code());
        var scanned=run(environment,"preview","--config",config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,scanned.code());
        Files.writeString(choices,"{\"formatVersion\":1,\"revision\":1,\"previewHash\":\""+json.readTree(scanned.output()).get("previewHash").asText()+"\"}\n"
            +"{\"rowNumber\":1,\"action\":\"UPDATE\",\"candidateNumber\":1,\"updateColumns\":[\"NOTE\"],\"nullOverwriteColumns\":[]}\n");
        var decided=run(environment,"decide","--config",config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());assertEquals(0,decided.code());
        String hash=json.readTree(decided.output()).get("planHash").asText();
        Path workspace=directory.resolve("apply-workspace"),localConfig=directory.resolve("apply-config.json");
        var settings=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(config.toFile());settings.put("workspace",workspace.toString());json.writeValue(localConfig.toFile(),settings);
        assertEquals(2,run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"apply","--config",localConfig.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan","0".repeat(64)).code());assertFalse(Files.exists(workspace));
        Path corrupt=directory.resolve("apply-corrupt.odto");byte[] bytes=Files.readAllBytes(plan);bytes[bytes.length/2]^=1;Files.write(corrupt,bytes);
        assertEquals(2,run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"apply","--config",localConfig.toString(),"--package",archive.toString(),"--plan",corrupt.toString(),"--confirm-plan",hash).code());assertFalse(Files.exists(workspace));
        var applied=run(environment,"apply","--config",localConfig.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash);
        assertEquals(0,applied.code(),applied.error());var report=json.readTree(applied.output());assertEquals("COMMITTED",report.get("outcome").asText());assertTrue(report.get("journalRecorded").asBoolean());assertTrue(report.get("cleanupComplete").asBoolean());
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT NOTE FROM "+fixture.qualified(fixture.table("_CLIT"))+" WHERE ID=1")){assertTrue(rows.next());assertEquals(rowSecret,rows.getString(1));}
        try(var keys=new Pkcs12KeyProvider(operatorStore,keyPassword.toCharArray())) {
            var recovered=new datatransfer.recovery.RunRecovery().load(workspace.resolve("runs").resolve(report.get("runId").asText()).resolve("journal.odtj"),keys);
            assertEquals(datatransfer.recovery.RunState.COMMITTED,recovered.state());assertEquals(hash,recovered.binding().planHash());assertEquals(1,recovered.mappings().size());
            Path unfinished=directory.resolve("unfinished.odtj");
            try(var pending=datatransfer.recovery.EncryptedRunJournal.create(unfinished,recovered.binding(),keys.recipient("operator"),keys.signing("operator-signer"))) {
                assertEquals(datatransfer.recovery.RunState.PREVIEWED,pending.state());
            }
            var pendingReport=run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"report","--config",config.toString(),"--journal",unfinished.toString());
            assertEquals(4,pendingReport.code());assertEquals("PREVIEWED",json.readTree(pendingReport.output()).get("state").asText());assertFalse(json.readTree(pendingReport.output()).get("reapplyAllowed").asBoolean());
            var pendingCheck=run(environment,"reconcile","--config",config.toString(),"--journal",unfinished.toString());assertEquals(4,pendingCheck.code());assertEquals("MISSING_DECISIONS",json.readTree(pendingCheck.output()).get("reason").asText());
        }
        assertEquals(3,run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"apply","--config",localConfig.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash).code());
        try(var runs=Files.list(workspace.resolve("runs"))){assertEquals(1,runs.filter(Files::isDirectory).count());}
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT COUNT(*) FROM "+fixture.qualified(fixture.table("_CLI"))+" WHERE NOTE='"+rowSecret+"'")){assertTrue(rows.next());assertEquals(2,rows.getInt(1));}
        Path journal=workspace.resolve("runs").resolve(report.get("runId").asText()).resolve("journal.odtj");
        var offline=run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"report","--config",localConfig.toString(),"--journal",journal.toString());
        assertEquals(0,offline.code());assertEquals("COMMITTED",json.readTree(offline.output()).get("state").asText());assertEquals(1,json.readTree(offline.output()).get("mappingCount").asInt());
        var observed=run(environment,"reconcile","--config",localConfig.toString(),"--journal",journal.toString());assertEquals(0,observed.code());
        assertEquals("OBSERVED_AFTER",json.readTree(observed.output()).get("observation").asText());assertFalse(json.readTree(observed.output()).get("reapplyAllowed").asBoolean());
        fixture.execute("UPDATE "+fixture.qualified(fixture.table("_CLIT"))+" SET NOTE='external-change' WHERE ID=1");fixture.connection().commit();
        var changed=run(environment,"reconcile","--config",localConfig.toString(),"--journal",journal.toString());assertEquals(4,changed.code());assertEquals("AMBIGUOUS",json.readTree(changed.output()).get("observation").asText());
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT NOTE FROM "+fixture.qualified(fixture.table("_CLIT"))+" WHERE ID=1")){assertTrue(rows.next());assertEquals("external-change",rows.getString(1));}
        Path stalePreview=directory.resolve("stale-preview.odto"),stalePlan=directory.resolve("stale-plan.odto");
        var rescanned=run(environment,"preview","--config",config.toString(),"--package",archive.toString(),"--output",stalePreview.toString());assertEquals(0,rescanned.code());
        String previousHash=json.readTree(scanned.output()).get("previewHash").asText();String nextHash=json.readTree(rescanned.output()).get("previewHash").asText();
        Files.writeString(choices,Files.readString(choices).replace(previousHash,nextHash));
        var redecided=run(environment,"decide","--config",config.toString(),"--package",archive.toString(),"--preview",stalePreview.toString(),"--choices",choices.toString(),"--output",stalePlan.toString());assertEquals(0,redecided.code());
        fixture.execute("UPDATE "+fixture.qualified(fixture.table("_CLIT"))+" SET NOTE='changed-after-preview' WHERE ID=1");fixture.connection().commit();
        var refused=run(environment,"apply","--config",localConfig.toString(),"--package",archive.toString(),"--plan",stalePlan.toString(),"--confirm-plan",json.readTree(redecided.output()).get("planHash").asText());
        assertEquals(3,refused.code());assertEquals("ROLLED_BACK",json.readTree(refused.output()).get("outcome").asText());assertTrue(json.readTree(refused.output()).get("journalRecorded").asBoolean());
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT NOTE FROM "+fixture.qualified(fixture.table("_CLIT"))+" WHERE ID=1")){assertTrue(rows.next());assertEquals("changed-after-preview",rows.getString(1));}
        Path brokenJournal=directory.resolve("corrupt-journal.odtj");byte[] journalBytes=Files.readAllBytes(journal);journalBytes[journalBytes.length-20]^=1;Files.write(brokenJournal,journalBytes);
        var broken=run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"reconcile","--config",config.toString(),"--journal",brokenJournal.toString());assertEquals(2,broken.code());assertTrue(broken.output().isEmpty());
        String selectedRun=report.get("runId").asText();
        var cleanup=run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"cleanup","--config",localConfig.toString(),"--runs",selectedRun);assertEquals(0,cleanup.code());
        var proposed=json.readTree(cleanup.output());assertEquals(1,proposed.get("runs").size());assertTrue(Files.exists(journal));String cleanupHash=proposed.get("cleanupHash").asText();
        assertEquals(2,run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"cleanup","--config",localConfig.toString(),"--runs",selectedRun,"--confirm-cleanup","0".repeat(64)).code());assertTrue(Files.exists(journal));
        var removed=run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"cleanup","--config",localConfig.toString(),"--runs",selectedRun,"--confirm-cleanup",cleanupHash);assertEquals(0,removed.code());assertTrue(json.readTree(removed.output()).get("complete").asBoolean());assertFalse(Files.exists(journal.getParent()));
        assertTrue(Files.exists(operatorStore));assertTrue(Files.exists(workspace.resolve("runs").resolve(json.readTree(refused.output()).get("runId").asText()).resolve("journal.odtj")));
        assertEquals(3,run(Map.of("ODT_TEST_KEY_PASSWORD",keyPassword),"apply","--config",localConfig.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash).code());
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT NOTE FROM "+fixture.qualified(fixture.table("_CLIT"))+" WHERE ID=1")){assertTrue(rows.next());assertEquals("changed-after-preview",rows.getString(1));}
    }

    private Result run(Map<String,String> values,String... arguments)throws Exception {
        var out=new StringWriter();var err=new StringWriter();int code;String launcher=System.getProperty("odt.test.launcher");
        if(launcher==null)code=Main.execute(arguments,new PrintWriter(out),new PrintWriter(err),values::get,ref->{throw new IOException("Unexpected prompt marker");});
        else {
            var result=OperatorTestEnvironment.runPortable(Path.of(launcher),directory,values,values.containsKey("ODT_TEST_DATABASE_PASSWORD"),arguments);
            code=result.code();out.write(result.output());err.write(result.error());
        }
        String combined=out.toString()+err;assertFalse(combined.contains(rowSecret));assertFalse(combined.contains(keyPassword));
        assertFalse(combined.contains("\"password\""));assertFalse(err.toString().contains(environment.get("ODT_TEST_DATABASE_PASSWORD")));
        assertFalse(combined.contains("Unexpected prompt marker"));return new Result(code,out.toString(),err.toString());
    }
    private void createKeys(Path destination,String recipient,String signer)throws Exception {
        generate("recipient."+recipient,destination);generate("signing."+signer,destination);
        var keys=KeyStore.getInstance("PKCS12");try(var input=Files.newInputStream(destination)){keys.load(input,keyPassword.toCharArray());}
        keys.setCertificateEntry("trusted."+signer,keys.getCertificate("signing."+signer));try(var output=Files.newOutputStream(destination)){keys.store(output,keyPassword.toCharArray());}
    }
    private void generate(String alias,Path destination)throws Exception {
        String executable=System.getProperty("os.name").startsWith("Windows")?"keytool.exe":"keytool";
        var command=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",executable).toString(),"-genkeypair","-alias",alias,"-keyalg","RSA","-keysize","3072","-sigalg","SHA256withRSA","-dname","CN=ODT Operator Test","-validity","1","-storetype","PKCS12","-keystore",destination.toString(),"-storepass:env","ODT_TEST_STOREPASS","-keypass:env","ODT_TEST_STOREPASS");
        command.environment().put("ODT_TEST_STOREPASS",keyPassword);command.redirectErrorStream(true);command.redirectOutput(directory.resolve("keytool.log").toFile());
        var process=command.start();if(!process.waitFor(30,TimeUnit.SECONDS)){process.destroyForcibly();fail("Test keytool süresi aşıldı.");}assertEquals(0,process.exitValue());
    }

    /**
     * Test komutunun çıkış kodunu ve denetlenen iki çıktı kanalını birlikte tutar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Result(int code,String output,String error){}
}
