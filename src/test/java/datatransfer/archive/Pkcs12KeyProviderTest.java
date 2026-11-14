package datatransfer.archive;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.security.*;
import java.io.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * JDK keytool ile oluşturulan geçici PKCS12 üzerinde parola, rol ayrımı ve güvenilir anahtar seçimini sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Pkcs12KeyProviderTest {
    @TempDir static Path directory;
    private Path store;
    private final char[] password=UUID.randomUUID().toString().toCharArray();
    @BeforeAll void createStore()throws Exception {
        store=directory.resolve("keys.p12");generate("recipient.local");generate("signing.sender");
        var keys=load();keys.setCertificateEntry("trusted.sender",keys.getCertificate("signing.sender"));keys.setCertificateEntry("recipient.peer",keys.getCertificate("recipient.local"));save(keys,store);
    }
    @AfterAll void erasePassword(){Arrays.fill(password,'\0');}
    @Test void loadsOnlyExplicitRolesAndUsesKeysForActualCrypto()throws Exception {
        try(var keys=new Pkcs12KeyProvider(store,password)) {
            assertEquals(Set.of("local","peer"),keys.recipientIds());assertEquals(Set.of("sender"),keys.signingIds());assertEquals(Set.of("sender"),keys.trustedSignerIds());
            var codec=new JoseCodec();var context=new CryptoContext(UUID.randomUUID(),0,"ROWS");byte[] payload={1,2,3};
            assertArrayEquals(payload,codec.decrypt(codec.encrypt(payload,context,keys.recipient("local"),1024),context,keys,1024));
            assertArrayEquals(payload,codec.verify(codec.sign(payload,context.packageId(),keys.signing("sender")),context.packageId(),keys));
            assertThrows(GeneralSecurityException.class,()->keys.recipientPrivate("peer"));
            assertThrows(GeneralSecurityException.class,()->keys.trustedSigner("local"));
            assertThrows(GeneralSecurityException.class,()->keys.recipient("sender"));
        }
    }
    @Test void rejectsWrongPasswordUnknownRolesAndMissingPrivateKeysWithoutLeakingInput()throws Exception {
        var error=assertThrows(IOException.class,()->new Pkcs12KeyProvider(store,"secret-password-marker".toCharArray()));
        assertFalse(error.toString().contains("secret-password-marker"));assertFalse(error.toString().contains(store.toString()));assertNull(error.getCause());
        var keys=load();keys.setCertificateEntry("untrusted.sender",keys.getCertificate("signing.sender"));Path unknown=directory.resolve("unknown.p12");save(keys,unknown);
        assertThrows(IOException.class,()->new Pkcs12KeyProvider(unknown,password));
        keys.deleteEntry("untrusted.sender");var certificate=keys.getCertificate("signing.sender");keys.deleteEntry("signing.sender");keys.setCertificateEntry("signing.sender",certificate);
        Path publicOnly=directory.resolve("public-signing.p12");save(keys,publicOnly);
        assertThrows(IOException.class,()->new Pkcs12KeyProvider(publicOnly,password));
    }
    @Test void doesNotTreatSigningCertificateAsImplicitTrustAndClosesKeyAccess()throws Exception {
        var storeWithoutTrust=load();storeWithoutTrust.deleteEntry("trusted.sender");Path path=directory.resolve("no-trust.p12");save(storeWithoutTrust,path);
        var keys=new Pkcs12KeyProvider(path,password);
        assertThrows(GeneralSecurityException.class,()->keys.trustedSigner("sender"));
        keys.close();assertThrows(IllegalStateException.class,()->keys.signing("sender"));
    }
    @Test void rotationKeepsOldPackagesReadableUntilOldPrivateKeyIsRemoved()throws Exception {
        var codec=new JoseCodec();var context=new CryptoContext(UUID.randomUUID(),0,"ROWS");byte[] plain={7,8,9};String old;
        try(var original=new Pkcs12KeyProvider(store,password)){old=codec.encrypt(plain,context,original.recipient("local"),1024);}
        Path rotated=directory.resolve("rotated.p12");Files.copy(store,rotated);generate("recipient.next",rotated);
        try(var keys=new Pkcs12KeyProvider(rotated,password)) {
            assertArrayEquals(plain,codec.decrypt(old,context,keys,1024));
            assertArrayEquals(plain,codec.decrypt(codec.encrypt(plain,context,keys.recipient("next"),1024),context,keys,1024));
        }
        var lost=KeyStore.getInstance("PKCS12");try(var input=Files.newInputStream(rotated)){lost.load(input,password);}lost.deleteEntry("recipient.local");save(lost,rotated);
        try(var keys=new Pkcs12KeyProvider(rotated,password)){assertThrows(IOException.class,()->codec.decrypt(old,context,keys,1024));}
    }
    private KeyStore load()throws Exception {var keys=KeyStore.getInstance("PKCS12");try(var input=Files.newInputStream(store)){keys.load(input,password);}return keys;}
    private void save(KeyStore keys,Path path)throws Exception {try(var output=Files.newOutputStream(path)){keys.store(output,password);}}
    private void generate(String alias)throws Exception {generate(alias,store);}
    private void generate(String alias,Path destination)throws Exception {
        String executable=System.getProperty("os.name").startsWith("Windows")?"keytool.exe":"keytool";
        var command=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",executable).toString(),"-genkeypair","-alias",alias,"-keyalg","RSA","-keysize","3072","-sigalg","SHA256withRSA","-dname","CN=ODT Test","-validity","1","-storetype","PKCS12","-keystore",destination.toString(),"-storepass:env","ODT_TEST_STOREPASS","-keypass:env","ODT_TEST_STOREPASS");
        command.environment().put("ODT_TEST_STOREPASS",new String(password));command.redirectErrorStream(true);command.redirectOutput(directory.resolve("keytool.log").toFile());
        var process=command.start();if(!process.waitFor(30,java.util.concurrent.TimeUnit.SECONDS)){process.destroyForcibly();fail("Test keytool süresi aşıldı.");}
        assertEquals(0,process.exitValue(),"Test keytool çalışması başarısız.");
    }
}
