package datatransfer.cli;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer operatör ayarının gizli değer kabul etmesini ve yanlış dosya konumuna çözülmesini sınar.
 * Geçici yerel dosyalar kullanır. Oracle bağlantısı açmaz ve gerçek ortam sırlarını okumaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OperatorConfigTest {
    @TempDir Path directory;

    @Test void resolvesPathsAgainstConfigurationDirectoryWithoutCreatingWorkspace()throws Exception {
        Path file=write(config());
        var result=new OperatorConfigLoader().read(file);
        assertEquals(directory.resolve("state"),result.workspace());
        assertEquals(directory.resolve("keys/package.p12"),result.packageKeys().path());
        assertEquals(directory.resolve("keys/operator.p12"),result.operatorKeys().path());
        assertEquals("source-password",result.source().credentialRef());
        assertEquals("ODT_SOURCE_PASSWORD",result.secretEnvironment().get("source-password"));
        assertFalse(Files.exists(result.workspace()));
        assertThrows(UnsupportedOperationException.class,()->result.secretEnvironment().put("x","Y"));
    }

    @Test void readsOptionalTcpsTrustAndResolvesItsPathWithoutOpeningTheStore()throws Exception {
        var result=assertDoesNotThrow(()->new OperatorConfigLoader().read(write(config().replace("\"transport\":\"TCP\"","\"transport\":\"TCPS\",\"tls\":"+tls()))));
        assertEquals(datatransfer.model.OracleTransport.TCPS,result.source().transport());
        var stored=new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(result.source());
        assertEquals(directory.resolve("trust/ca.p12").toString(),stored.at("/tls/trustStore").asText());
        assertEquals("PKCS12",stored.at("/tls/trustStoreType").asText());assertEquals("tls-password",stored.at("/tls/passwordRef").asText());
        assertFalse(Files.exists(directory.resolve("trust/ca.p12")));assertFalse(Files.exists(result.workspace()));
    }

    @Test void readsDeliveredTcpsExampleWithoutOpeningStoresOrWorkspace()throws Exception {
        var result=new OperatorConfigLoader().read(Path.of("examples/operator-tcps.example.json"));
        assertEquals("PKCS12",result.source().tls().trustStoreType());assertEquals("JKS",result.target().tls().trustStoreType());
        assertEquals("source-trust-password",result.source().tls().passwordRef());assertEquals("target-trust-password",result.target().tls().passwordRef());
        assertNotEquals(result.source().tls().trustStore(),result.target().tls().trustStore());
        assertEquals("ODT_SOURCE_TRUST_PASSWORD",result.secretEnvironment().get(result.source().tls().passwordRef()));
    }

    @ParameterizedTest @ValueSource(strings={"null","{}",
        "{\"trustStore\":\"ca.p12\",\"trustStoreType\":\"NONE\",\"passwordRef\":\"tls-password\"}",
        "{\"trustStore\":\"ca.p12\",\"trustStoreType\":\"PKCS12\",\"passwordRef\":\"tls-password\",\"password\":\"tls-store-secret\"}",
        "{\"trustStore\":7,\"trustStoreType\":\"PKCS12\",\"passwordRef\":\"tls-password\"}",
        "{\"trustStore\":\"ca.p12\",\"trustStoreType\":\"PKCS12\",\"passwordRef\":\"bad reference\"}"})
    void rejectsIncompleteUnsafeOrCoercedTlsConfiguration(String tls)throws Exception {
        var failure=assertThrows(IOException.class,()->new OperatorConfigLoader().read(write(config().replace("\"transport\":\"TCP\"","\"transport\":\"TCPS\",\"tls\":"+tls))));
        assertFalse(failure.toString().contains("tls-store-secret"));assertNull(failure.getCause());
    }

    @Test void rejectsPrivateTrustOnPlainTcp()throws Exception {
        assertThrows(IOException.class,()->new OperatorConfigLoader().read(write(config().replace("\"transport\":\"TCP\"","\"transport\":\"TCP\",\"tls\":"+tls()))));
    }

    @Test void rejectsNumericAndBooleanValuesInTextFields()throws Exception {
        for(String invalid:List.of(config().replace("\"host\":\"example.test\"","\"host\":123"),
            config().replace("\"username\":\"SOURCE_USER\"","\"username\":true"),
            config().replace("\"path\":\"keys/package.p12\"","\"path\":7"),
            config().replace("\"passwordRef\":\"key-password\"","\"passwordRef\":true")))
            assertThrows(IOException.class,()->new OperatorConfigLoader().read(write(invalid)));
    }

    @ParameterizedTest @ValueSource(strings={"sqlplus","sqlcl"})
    void refusesMissingNativePrivateTrustBeforeSecretsOrWorkspace(String mode)throws Exception {
        Path file=write(config().replace("\"transport\":\"TCP\"","\"transport\":\"TCPS\",\"tls\":"+tls()));
        var output=new java.io.StringWriter();var errors=new java.io.StringWriter();
        int result=Main.execute(new String[]{"apply","--config",file.toString(),"--package",directory.resolve("missing.odtp").toString(),"--plan",directory.resolve("missing.odto").toString(),"--confirm-plan","0".repeat(64),"--mode",mode,"--client",directory.resolve("missing.exe").toString()},
            new java.io.PrintWriter(output),new java.io.PrintWriter(errors),name->{throw new AssertionError("Sır istenmemeli.");},reference->{throw new AssertionError("Sır istenmemeli.");});
        assertEquals(2,result);assertTrue(output.toString().isBlank());assertFalse(Files.exists(directory.resolve("state")));
    }

    @ParameterizedTest @ValueSource(strings={
        "\"password\":\"must-never-leak\",",
        "\"formatVersion\":1,",
        "\"unknown\":true,"
    })
    void rejectsUnknownSecretAndDuplicateFieldsWithoutEchoingInput(String extra)throws Exception {
        var error=assertThrows(IOException.class,()->new OperatorConfigLoader().read(write(config().replaceFirst("\\{","{"+extra))));
        assertFalse(error.toString().contains("must-never-leak"));
        assertNull(error.getCause());
    }

    @ParameterizedTest @ValueSource(strings={"\"1\"","1.5","2","null"})
    void rejectsCoercedOrUnsupportedVersion(String version)throws Exception {
        assertThrows(IOException.class,()->new OperatorConfigLoader().read(write(config().replace("\"formatVersion\":1","\"formatVersion\":"+version))));
    }

    @Test void rejectsTrailingJsonMalformedUtf8AndOversizedFiles()throws Exception {
        assertThrows(IOException.class,()->new OperatorConfigLoader().read(write(config()+" {}")));
        Path malformed=directory.resolve("malformed.json");Files.write(malformed,new byte[]{(byte)0xc3,0x28});
        assertThrows(IOException.class,()->new OperatorConfigLoader().read(malformed));
        Path oversized=directory.resolve("oversized.json");Files.writeString(oversized," ".repeat(1_048_577));
        assertThrows(IOException.class,()->new OperatorConfigLoader().read(oversized));
    }

    @Test void rejectsNestedPasswordsAndUnusableSecretReferences()throws Exception {
        for(String invalid:List.of(
            config().replace("\"host\":\"example.test\"","\"password\":\"must-never-leak\",\"host\":\"example.test\""),
            config().replace("ODT_SOURCE_PASSWORD","bad env name"),
            config().replace("source-password","bad reference"),
            config().replace("\"passwordRef\":\"key-password\"","\"passwordRef\":null"),
            config().replace("\"workspace\":\"state\"","\"workspace\":\"\""))) {
            var error=assertThrows(IOException.class,()->new OperatorConfigLoader().read(write(invalid)));
            assertFalse(error.toString().contains("must-never-leak"));assertNull(error.getCause());
        }
    }

    private Path write(String text)throws IOException {Path path=directory.resolve(UUID.randomUUID()+".json");Files.writeString(path,text,StandardCharsets.UTF_8);return path;}
    private String tls(){return "{\"trustStore\":\"trust/ca.p12\",\"trustStoreType\":\"PKCS12\",\"passwordRef\":\"tls-password\"}";}
    private String config(){return """
        {"formatVersion":1,"workspace":"state",
         "source":{"host":"example.test","port":1521,"serviceName":"SOURCE","username":"SOURCE_USER","credentialRef":"source-password","transport":"TCP"},
         "target":{"host":"example.test","port":1521,"serviceName":"TARGET","username":"TARGET_USER","credentialRef":"target-password","transport":"TCP"},
         "packageKeys":{"path":"keys/package.p12","passwordRef":"key-password","recipientId":"package-recipient","signingId":"package-signer"},
         "operatorKeys":{"path":"keys/operator.p12","passwordRef":"operator-password","recipientId":"operator-recipient","signingId":"operator-signer"},
         "secretEnvironment":{"source-password":"ODT_SOURCE_PASSWORD"}}
        """;}
}
