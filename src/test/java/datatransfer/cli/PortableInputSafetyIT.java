package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import datatransfer.archive.*;
import datatransfer.model.*;
import datatransfer.oracle.OracleTestFixture;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer paket komutlarında unique çakışmasını ve geçersiz paketlerin yazım öncesi reddini sınar.
 * Gerçek Oracle fixture'ı, gerçek anahtarlar ve ayrı ürün süreçleri kullanır. Geçerli kontrol aktarımı da yürütülür.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class PortableInputSafetyIT {
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();

    @Test void refusesNewIdWhenAnotherTargetOwnsTheUniqueBusinessKey()throws Exception {
        requireLauncher();
        try(var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            Path profile=prepare(fixture,true);Path archive=directory.resolve("source.odtp"),preview=directory.resolve("preview.odto"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odto");
            export(operator,profile,archive);
            var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,scanned.code(),scanned.error());
            var report=operator.run(false,"report","--config",operator.config.toString(),"--preview",preview.toString());assertEquals(0,report.code(),report.error());
            var rendered=json.readTree(report.output());assertEquals("VERIFIED",rendered.at("/rows/0/status").asText());assertEquals("BUSINESS_MATCH",rendered.at("/rows/0/reason").asText());assertEquals(1,rendered.at("/rows/0/candidates").size());
            assertFalse(report.output().contains("sensitive-code"));assertFalse(report.output().contains("sentinel-code"));
            choices(choices,json.readTree(scanned.output()).get("previewHash").asText(),1,"INSERT_NEW",null);
            var rejected=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());
            assertEquals(2,rejected.code());assertTrue(rejected.output().isBlank());assertFalse(Files.exists(plan));assertFalse(Files.exists(operator.workspace));assertOriginal(fixture,true);
            choices(choices,json.readTree(scanned.output()).get("previewHash").asText(),2,"SKIP_REUSE",1);
            var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());assertEquals(0,decided.code(),decided.error());
            var applied=operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",json.readTree(decided.output()).get("planHash").asText());
            assertEquals(0,applied.code(),applied.error());assertEquals("COMMITTED",json.readTree(applied.output()).get("outcome").asText());assertOriginal(fixture,true);assertEquals(100,next(fixture));
            assertFalse(rejected.error().contains("sensitive-code"));assertFalse(applied.output().contains("sensitive-code"));
        }
    }

    @Test void rejectsEachInvalidPackageBeforeStartingWorkAndThenAcceptsTheOriginal()throws Exception {
        requireLauncher();
        try(var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            Path profile=prepare(fixture,false),archive=directory.resolve("source.odtp"),preview=directory.resolve("preview.odto"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odto");export(operator,profile,archive);
            var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,scanned.code(),scanned.error());
            choices(choices,json.readTree(scanned.output()).get("previewHash").asText(),1,"INSERT_NEW",null);
            var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());assertEquals(0,decided.code(),decided.error());
            String hash=json.readTree(decided.output()).get("planHash").asText();assertFalse(Files.exists(operator.workspace));
            try(var keys=new Pkcs12KeyProvider(directory.resolve("package.p12"),operator.password.toCharArray())) {
                for(var variant:PackageAcceptanceMutations.Kind.values()) {
                    Path invalid=directory.resolve(variant.name()+".odtp");PackageAcceptanceMutations.write(archive,invalid,variant,keys);
                    rejectApply(operator,fixture,operator.config,invalid,plan,hash);
                }
            }
            Path wrongStore=directory.resolve("wrong-recipient.p12"),wrongConfig=wrongRecipient(operator,wrongStore);
            try(var original=new Pkcs12KeyProvider(directory.resolve("package.p12"),operator.password.toCharArray());var wrong=new Pkcs12KeyProvider(wrongStore,operator.password.toCharArray())) {
                assertEquals(original.recipientIds(),wrong.recipientIds());assertNotEquals(original.recipientPrivate("recipient").getModulus(),wrong.recipientPrivate("recipient").getModulus());
                assertEquals(original.trustedSigner("sender"),wrong.trustedSigner("sender"));
            }
            rejectApply(operator,fixture,wrongConfig,archive,plan,hash);assertEquals(100,next(fixture));
            var applied=operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash);assertEquals(0,applied.code(),applied.error());
            assertEquals("COMMITTED",json.readTree(applied.output()).get("outcome").asText());assertTrue(Files.isDirectory(operator.workspace));
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT ID,CODE FROM "+q(fixture,"_ST")+" ORDER BY ID")) {
                assertTrue(rows.next());assertEquals(0,rows.getInt(1));assertEquals("sentinel-code",rows.getString(2));assertTrue(rows.next());assertEquals(101,rows.getInt(1));assertEquals("sensitive-code",rows.getString(2));assertFalse(rows.next());
            }
            assertEquals(102,next(fixture));assertFalse(applied.output().contains("sensitive-code"));
        }
    }
    private void rejectApply(OperatorTestEnvironment operator,OracleTestFixture fixture,Path config,Path archive,Path plan,String hash)throws Exception {
        var result=operator.run(true,"apply","--config",config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash);
        assertEquals(2,result.code(),archive.getFileName().toString());assertTrue(result.output().isBlank());assertFalse(result.error().contains("sensitive-code"));
        assertFalse(Files.exists(operator.workspace));assertOriginal(fixture,false);
    }
    private Path wrongRecipient(OperatorTestEnvironment operator,Path path)throws Exception {
        char[] password=operator.password.toCharArray();
        try {
            var keys=KeyStore.getInstance("PKCS12");try(var input=Files.newInputStream(directory.resolve("package.p12"))){keys.load(input,password);}
            keys.setKeyEntry("recipient.recipient",keys.getKey("signing.sender",password),password,keys.getCertificateChain("signing.sender"));
            try(var output=Files.newOutputStream(path,StandardOpenOption.CREATE_NEW)){keys.store(output,password);}
        }finally{Arrays.fill(password,'\0');}
        var config=(ObjectNode)json.readTree(operator.config.toFile());((ObjectNode)config.get("packageKeys")).put("path",path.toString());Path changed=directory.resolve("wrong-recipient.json");json.writeValue(changed.toFile(),config);return changed;
    }
    private Path prepare(OracleTestFixture fixture,boolean collision)throws Exception {
        String columns="ID NUMBER PRIMARY KEY,CODE VARCHAR2(40 CHAR) NOT NULL UNIQUE";fixture.createTable("_SS",columns);fixture.createTableWithImmediateSegments("_ST",columns);fixture.createSequence("_SQ");
        fixture.execute("INSERT INTO "+q(fixture,"_SS")+" VALUES(1,'sensitive-code')");fixture.execute("INSERT INTO "+q(fixture,"_ST")+" VALUES(0,'sentinel-code')");if(collision)fixture.execute("INSERT INTO "+q(fixture,"_ST")+" VALUES(90,'sensitive-code')");fixture.connection().commit();fixture.awaitFlashbackReady("_SS");fixture.awaitFlashbackReady("_ST");
        var table=new TableProfile(fixture.table("_SS"),fixture.table("_ST"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,true),new ColumnRule("CODE",OracleType.VARCHAR2,false,true,false,true)),List.of("CODE"),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_SQ")));
        var profile=new Profile(1,"portable-input-safety",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"1")))),List.of())),List.of(),TransferLimits.defaults());
        Path path=directory.resolve("profile.json");json.writeValue(path.toFile(),profile);return path;
    }
    private void export(OperatorTestEnvironment operator,Path profile,Path archive)throws Exception {var result=operator.run(true,"export","--config",operator.config.toString(),"--profile",profile.toString(),"--output",archive.toString());assertEquals(0,result.code(),result.error());assertEquals(1,json.readTree(result.output()).get("rowCount").asInt());}
    private void choices(Path path,String hash,int revision,String action,Integer candidate)throws Exception {Files.writeString(path,json.writeValueAsString(Map.of("formatVersion",1,"revision",revision,"previewHash",hash))+"\n{\"rowNumber\":1,\"action\":\""+action+"\",\"candidateNumber\":"+candidate+",\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n");}
    private static void requireLauncher(){String launcher=System.getProperty("odt.test.launcher");assertNotNull(launcher,"Kabul için açılmış paketin odt.test.launcher yolu gerekli.");assertTrue(Files.isRegularFile(Path.of(launcher)));}
    private static void assertOriginal(OracleTestFixture fixture,boolean collision)throws Exception {try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT ID,CODE FROM "+q(fixture,"_ST")+" ORDER BY ID")){assertTrue(rows.next());assertEquals(0,rows.getInt(1));assertEquals("sentinel-code",rows.getString(2));if(collision){assertTrue(rows.next());assertEquals(90,rows.getInt(1));assertEquals("sensitive-code",rows.getString(2));}assertFalse(rows.next());}}
    private static int next(OracleTestFixture fixture)throws Exception {try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT "+q(fixture,"_SQ")+".NEXTVAL FROM DUAL")){assertTrue(rows.next());return rows.getInt(1);}}
    private static String q(OracleTestFixture fixture,String suffix){return fixture.qualified(fixture.table(suffix));}
}
