package datatransfer.sqlclient;

import datatransfer.model.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer özel güven ayarını gerçek SQL*Plus ve SQLcl ile yerel TLS sunucusunda sınar.
 * Sunucu Oracle protokolü uygulamaz. El sıkışması kanıtı gerçek Oracle TCPS kabulünün yerine geçmez.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SqlClientTlsIT {
    @TempDir static Path directory;
    private final String password=UUID.randomUUID().toString();
    private KeyStore identityA,identityB;
    @BeforeAll void certificates()throws Exception {identityA=identity("a");identityB=identity("b");}

    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void appliesOnlySelectedTrustWithRealClient(ClientExecutable.Kind kind)throws Exception {
        var client=SqlClientTestSupport.client(kind);
        for(String type:List.of("JKS","PKCS12")) {
            assertHandshake(client,type,identityA,true);
            assertHandshake(client,type,identityB,false);
        }
    }

    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void rejectsInvalidStoreBeforeDatabaseSecretWorkspaceOrNetwork(ClientExecutable.Kind kind)throws Exception {
        var client=SqlClientTestSupport.client(kind);Path parent=Files.createDirectory(directory.resolve("invalid-"+kind));
        try(var peer=new Peer(identityA,password)) {
            var profile=profile(peer.port(),directory.resolve("missing.p12"),"PKCS12");
            assertThrows(IOException.class,()->SqlClientChannel.open(client,profile,reference->{throw new AssertionError("Sır istenmemeli.");},parent,Duration.ofSeconds(12)));
            assertFalse(peer.accepted.get());try(var children=Files.list(parent)){assertEquals(0,children.count());}
        }
    }

    private void assertHandshake(ClientExecutable client,String type,KeyStore trust,boolean expected)throws Exception {
        Path parent=Files.createDirectory(directory.resolve("native trust ğ "+UUID.randomUUID()));Path path=parent.resolve("trust.store");
        var store=KeyStore.getInstance(type);store.load(null,null);store.setCertificateEntry("trusted",trust.getCertificate("server"));save(store,path);
        var secrets=new ArrayList<char[]>();var requestedAt=new ArrayList<Long>();long started=System.nanoTime();
        try(var peer=new Peer(identityA,password)) {
            var trace=new SqlClientTrace();var factory=trace.factory(selected->SqlClientChannel.open(selected,profile(peer.port(),path,type),reference->{
                requestedAt.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
                char[] value=(reference.equals("tls-password")?password:"database-local-secret").toCharArray();secrets.add(value);return value;
            },parent,Duration.ofSeconds(12)));
            assertThrows(IOException.class,()->factory.open(client));
            assertEquals(expected,peer.handshake(),client.kind()+" "+type+" özel güven uygulanmadı. accepted="+peer.accepted.get()+" phase="+peer.phase+" credentialMillis="+requestedAt+trace.summary());
        }finally{for(char[] secret:secrets)for(char value:secret)assertEquals('\0',value);}
    }
    private ConnectionProfile profile(int port,Path path,String type){return new ConnectionProfile("localhost",port,"LOCAL_CONTROL","TLS_TEST","database",OracleTransport.TCPS,new TlsProfile(path,type,"tls-password"));}
    private void save(KeyStore store,Path path)throws Exception {char[] secret=password.toCharArray();try(var output=Files.newOutputStream(path,StandardOpenOption.CREATE_NEW)){store.store(output,secret);}finally{Arrays.fill(secret,'\0');}}
    private KeyStore identity(String id)throws Exception {
        Path path=directory.resolve("identity-"+id+".p12");String name=System.getProperty("os.name").startsWith("Windows")?"keytool.exe":"keytool";
        var builder=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",name).toString(),"-genkeypair","-alias","server","-keyalg","RSA","-keysize","3072","-sigalg","SHA256withRSA","-dname","CN=localhost","-ext","SAN=dns:localhost,ip:127.0.0.1","-validity","2","-storetype","PKCS12","-keystore",path.toString(),"-storepass:env","ODT_TLS_TEST_PASSWORD","-keypass:env","ODT_TLS_TEST_PASSWORD");
        builder.environment().put("ODT_TLS_TEST_PASSWORD",password);for(String key:List.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS"))builder.environment().remove(key);
        builder.redirectErrorStream(true).redirectOutput(directory.resolve("keytool-"+id+".log").toFile());var process=builder.start();
        try{assertTrue(process.waitFor(30,TimeUnit.SECONDS));assertEquals(0,process.exitValue());}finally{if(process.isAlive()){process.destroyForcibly();assertTrue(process.waitFor(10,TimeUnit.SECONDS));}}
        char[] secret=password.toCharArray();try(var input=Files.newInputStream(path)){var result=KeyStore.getInstance("PKCS12");result.load(input,secret);return result;}finally{Arrays.fill(secret,'\0');}
    }

    /**
     * Testin sahip olduğu loopback TLS soketini açar ve sertifika doğrulama sonucunu gözler.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    private static final class Peer implements AutoCloseable {
        private final SSLServerSocket listener;private final ExecutorService worker=Executors.newVirtualThreadPerTaskExecutor();
        private final Future<Boolean> result;private final AtomicBoolean accepted=new AtomicBoolean();private volatile SSLSocket socket;private volatile String phase="ACCEPT";
        Peer(KeyStore identity,String password)throws Exception {
            var keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());char[] secret=password.toCharArray();try{keys.init(identity,secret);}finally{Arrays.fill(secret,'\0');}
            // SQLcl başlangıç ve bağlantı adımlarının ayrı 12 saniyelik sınırları vardır.
            // Kabul soketi bu iki adım bitmeden kapanmaz. Ürünün bekleme süresi değiştirilmez.
            var context=SSLContext.getInstance("TLS");context.init(keys.getKeyManagers(),null,null);listener=(SSLServerSocket)context.getServerSocketFactory().createServerSocket(0,1,InetAddress.getByName("127.0.0.1"));listener.setSoTimeout(25000);
            result=worker.submit(()->{try(var connection=(SSLSocket)listener.accept()){socket=connection;accepted.set(true);phase="HANDSHAKE";connection.setSoTimeout(5000);connection.startHandshake();phase="COMPLETE";connection.getOutputStream().write(0);return true;}catch(IOException failure){phase+="_"+(failure instanceof SocketTimeoutException?"TIMEOUT":"IO");return false;}});
        }
        int port(){return listener.getLocalPort();}
        boolean handshake()throws Exception{return result.get(7,TimeUnit.SECONDS);}
        @Override public void close()throws Exception {listener.close();if(socket!=null)socket.close();worker.shutdownNow();assertTrue(worker.awaitTermination(7,TimeUnit.SECONDS));}
    }
}
