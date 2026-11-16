package datatransfer.oracle;

import datatransfer.model.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer özel TCPS güvenini gerçek yerel TLS el sıkışmasıyla sınar.
 * Kontrol sunucusu Oracle protokolü uygulamaz. Başarılı veritabanı bağlantısı veya gerçek TCPS kabulü değildir.
 * Sırlar yalnız bu testin geçici dosyaları ve süreçlerinde kullanılır.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OracleTlsConnectionTest {
    @TempDir static Path directory;
    private final String storePassword=UUID.randomUUID().toString(),databasePassword="local-tls-database-secret";
    private final List<char[]> resolved=new ArrayList<>();
    private KeyStore identityA,identityB;
    @BeforeAll void certificates()throws Exception {
        identityA=identity("a");identityB=identity("b");
        for(String type:List.of("JKS","PKCS12")) {
            trust("a",type,identityA);trust("b",type,identityB);
        }
    }
    @AfterEach void clearedSecretArrays(){for(char[] value:resolved){for(char item:value)assertEquals('\0',item);}resolved.clear();}

    @ParameterizedTest @ValueSource(strings={"PKCS12","JKS"})
    void appliesIndependentTrustPerConnectionWithoutChangingGlobalTrust(String type)throws Exception {
        var before=globalTrust();var defaultContext=SSLContext.getDefault();
        assertHandshake(identityA,trustPath("a",type),type,true);
        assertHandshake(identityA,trustPath("b",type),type,false);
        assertHandshake(identityB,trustPath("b",type),type,true);
        assertTrue(before.equals(globalTrust()),"JVM genel TLS ayarı değişti.");assertSame(defaultContext,SSLContext.getDefault());
    }

    @Test void rejectsWrongStorePasswordBeforeRequestingDatabaseCredentialsOrConnecting()throws Exception {
        try(var peer=new Peer(identityA,storePassword)) {
            var connection=profile(peer.port(),trustPath("a","PKCS12"),"PKCS12");
            var failure=assertThrows(IOException.class,()->new OracleConnector(reference->{
                assertEquals("tls-password",reference);char[] value="wrong-private-store-password".toCharArray();resolved.add(value);return value;
            }).open(connection));
            assertFalse(peer.accepted.get());assertFalse(failure.toString().contains("wrong-private-store-password"));assertNull(failure.getCause());
        }
    }

    @Test void rejectsMissingEmptyPrivateKeyAndOversizedStoresWithoutNetwork()throws Exception {
        Path empty=directory.resolve("empty.p12");var emptyStore=KeyStore.getInstance("PKCS12");emptyStore.load(null,null);save(emptyStore,empty);
        Path huge=directory.resolve("too-large.p12");try(var channel=java.nio.channels.FileChannel.open(huge,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){channel.position(16*1024*1024);channel.write(java.nio.ByteBuffer.wrap(new byte[]{0}));}
        for(Path path:List.of(directory.resolve("missing.p12"),empty,directory.resolve("identity-a.p12"),huge)) {
            try(var peer=new Peer(identityA,storePassword)) {
                var failure=assertThrows(IOException.class,()->new OracleConnector(reference->{assertEquals("tls-password",reference);return secret(storePassword);}).open(profile(peer.port(),path,"PKCS12")));
                assertFalse(peer.accepted.get());assertNull(failure.getCause());assertFalse(failure.toString().contains(storePassword));
            }
        }
    }
    @Test void accepts256CertificateEntriesButRejectsTheNextBeforeNetwork()throws Exception {
        var store=KeyStore.getInstance("JKS");store.load(null,null);
        for(int index=0;index<256;index++)store.setCertificateEntry("trust-"+index,identityA.getCertificate("server"));
        Path boundary=directory.resolve("boundary.jks");save(store,boundary);assertHandshake(identityA,boundary,"JKS",true);
        store.setCertificateEntry("extra",identityA.getCertificate("server"));Path overflow=directory.resolve("overflow.jks");save(store,overflow);
        try(var peer=new Peer(identityA,storePassword)) {
            assertThrows(IOException.class,()->new OracleConnector(reference->{assertEquals("tls-password",reference);return secret(storePassword);}).open(profile(peer.port(),overflow,"JKS")));
            assertFalse(peer.accepted.get());
        }
    }
    @Test void createsNativeWalletContainingOnlyDistinctSelectedCertificates()throws Exception {
        var store=KeyStore.getInstance("JKS");store.load(null,null);
        for(int index=0;index<256;index++)store.setCertificateEntry("trust-"+index,(index%2==0?identityA:identityB).getCertificate("server"));
        Path path=directory.resolve("native-distinct.jks");save(store,path);
        byte[] encoded=assertDoesNotThrow(()->OracleTlsContext.nativeWallet(profile(443,path,"JKS").tls(),reference->{assertEquals("tls-password",reference);return secret(storePassword);}));
        var wallet=KeyStore.getInstance("SSO",new oracle.security.pki.OraclePKIProvider());wallet.load(new ByteArrayInputStream(encoded),null);
        var certificates=new HashSet<java.security.cert.Certificate>();var aliases=wallet.aliases();
        while(aliases.hasMoreElements()){String alias=aliases.nextElement();assertTrue(wallet.isCertificateEntry(alias));certificates.add(wallet.getCertificate(alias));}
        assertEquals(Set.of(identityA.getCertificate("server"),identityB.getCertificate("server")),certificates);assertEquals(2,wallet.size());
    }
    private void assertHandshake(KeyStore identity,Path trust,String type,boolean expected)throws Exception {
        try(var peer=new Peer(identity,storePassword)) {
            var failure=assertThrows(SQLException.class,()->new OracleConnector(reference->switch(reference){case "tls-password"->secret(storePassword);case "database"->secret(databasePassword);default->throw new IOException("Beklenmeyen sır referansı.");}).open(profile(peer.port(),trust,type)));
            assertEquals(expected,peer.result.get(7,TimeUnit.SECONDS));assertTrue(peer.accepted.get());assertNull(failure.getCause());
            assertFalse(failure.toString().contains(storePassword));assertFalse(failure.toString().contains(databasePassword));
        }
    }
    private ConnectionProfile profile(int port,Path trust,String type){return new ConnectionProfile("127.0.0.1",port,"LOCAL_CONTROL","TLS_TEST","database",OracleTransport.TCPS,new TlsProfile(trust,type,"tls-password"));}
    private char[] secret(String value){char[] result=value.toCharArray();resolved.add(result);return result;}
    private Map<String,String> globalTrust(){var result=new LinkedHashMap<String,String>();for(String key:List.of("javax.net.ssl.trustStore","javax.net.ssl.trustStorePassword","javax.net.ssl.trustStoreType","javax.net.ssl.keyStore","javax.net.ssl.keyStorePassword","javax.net.ssl.keyStoreType"))result.put(key,System.getProperty(key));return result;}
    private Path trustPath(String id,String type){return directory.resolve("trust-"+id+(type.equals("JKS")?".jks":".p12"));}
    private void trust(String id,String type,KeyStore identity)throws Exception {var store=KeyStore.getInstance(type);store.load(null,null);store.setCertificateEntry("server",identity.getCertificate("server"));save(store,trustPath(id,type));}
    private void save(KeyStore store,Path path)throws Exception {char[] password=storePassword.toCharArray();try(var output=Files.newOutputStream(path,StandardOpenOption.CREATE_NEW)){store.store(output,password);}finally{Arrays.fill(password,'\0');}}
    private KeyStore identity(String id)throws Exception {
        Path path=directory.resolve("identity-"+id+".p12");String executable=System.getProperty("os.name").startsWith("Windows")?"keytool.exe":"keytool";
        var builder=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",executable).toString(),"-genkeypair","-alias","server","-keyalg","RSA","-keysize","3072","-sigalg","SHA256withRSA","-dname","CN=localhost","-ext","SAN=dns:localhost,ip:127.0.0.1","-validity","2","-storetype","PKCS12","-keystore",path.toString(),"-storepass:env","ODT_TLS_TEST_STOREPASS","-keypass:env","ODT_TLS_TEST_STOREPASS");
        builder.environment().put("ODT_TLS_TEST_STOREPASS",storePassword);for(String key:List.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS"))builder.environment().remove(key);builder.redirectErrorStream(true).redirectOutput(directory.resolve("keytool-"+id+".log").toFile());
        var process=builder.start();try{assertTrue(process.waitFor(30,TimeUnit.SECONDS));assertEquals(0,process.exitValue());}finally{if(process.isAlive()){process.destroyForcibly();assertTrue(process.waitFor(10,TimeUnit.SECONDS));}}
        char[] password=storePassword.toCharArray();try(var input=Files.newInputStream(path)){var store=KeyStore.getInstance("PKCS12");store.load(input,password);return store;}finally{Arrays.fill(password,'\0');}
    }
    /**
     * Gerçek TLS sunucusunu yalnız loopback üzerinde açar. El sıkışması sonrası Oracle olmayan tek bayt gönderir.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    private static final class Peer implements AutoCloseable {
        private final SSLServerSocket listener;private final ExecutorService worker=Executors.newVirtualThreadPerTaskExecutor();
        private final Future<Boolean> result;private final AtomicBoolean accepted=new AtomicBoolean();private volatile SSLSocket socket;
        Peer(KeyStore identity,String password)throws Exception {
            var keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());char[] secret=password.toCharArray();try{keys.init(identity,secret);}finally{Arrays.fill(secret,'\0');}
            var context=SSLContext.getInstance("TLS");context.init(keys.getKeyManagers(),null,null);listener=(SSLServerSocket)context.getServerSocketFactory().createServerSocket(0,1,InetAddress.getByName("127.0.0.1"));listener.setSoTimeout(5000);
            result=worker.submit(()->{try(var connection=(SSLSocket)listener.accept()){socket=connection;accepted.set(true);connection.setSoTimeout(5000);connection.startHandshake();connection.getOutputStream().write(0);return true;}catch(IOException failure){return false;}});
        }
        int port(){return listener.getLocalPort();}
        @Override public void close()throws Exception {listener.close();if(socket!=null)socket.close();worker.shutdownNow();assertTrue(worker.awaitTermination(7,TimeUnit.SECONDS));}
    }
}
