package datatransfer.oracle;

import datatransfer.model.TlsProfile;
import java.io.*;
import java.nio.file.Files;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import javax.net.ssl.*;

/**
 * Oracle Data Transfer için seçilen sertifikalardan JDBC TLS bağlamı ve native istemci wallet baytlarını oluşturur.
 * JVM güven ayarını değiştirmez. Özel anahtar içeren, boş veya sınırı aşan depoyu ağ bağlantısından önce reddeder.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
public final class OracleTlsContext {
    private static final int MAX_STORE_BYTES=16*1024*1024;
    private OracleTlsContext(){}
    /** Parolayı yalnız yükleme sırasında kullanır. Dosya içeriğini ve sır dizisini hata yolunda da temizler. */
    static SSLContext create(TlsProfile profile,CredentialProvider credentials)throws IOException {
        try {
            var store=load(profile,credentials);
            var managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());managers.init(store);
            var context=SSLContext.getInstance("TLS");context.init(new KeyManager[0],managers.getTrustManagers(),null);return context;
        }catch(IOException|GeneralSecurityException|RuntimeException failure){throw invalid();}
    }
    /** Native apply için depo koşullarını ID tahsisi ve çalışma klasörü oluşturmadan doğrular. */
    public static void validate(TlsProfile profile,CredentialProvider credentials)throws IOException {load(profile,credentials);}
    /** Yalnız güven sertifikalarını içeren auto-login-only wallet üretir. Parola ve istemci özel anahtarı taşımaz. */
    public static byte[] nativeWallet(TlsProfile profile,CredentialProvider credentials)throws IOException {
        try {
            var store=load(profile,credentials);var wallet=new oracle.security.pki.OracleWallet();wallet.createSSO();
            var distinct=new java.util.HashSet<java.security.cert.Certificate>();
            var aliases=store.aliases();while(aliases.hasMoreElements()) {
                var certificate=store.getCertificate(aliases.nextElement());
                if(distinct.add(certificate))wallet.importCert(new ByteArrayInputStream(certificate.getEncoded()),true);
            }
            byte[] bytes=wallet.getWalletArrayB(true);if(bytes.length>MAX_STORE_BYTES)throw invalid();return bytes;
        }catch(IOException|GeneralSecurityException|RuntimeException failure){throw invalid();}
    }
    private static KeyStore load(TlsProfile profile,CredentialProvider credentials)throws IOException {
        byte[] encoded=null;char[] password=null;
        try {
            try(var input=Files.newInputStream(profile.trustStore())){encoded=input.readNBytes(MAX_STORE_BYTES+1);}
            if(encoded.length>MAX_STORE_BYTES)throw invalid();
            password=credentials.resolve(profile.passwordRef());if(password==null||password.length==0||password.length>4096)throw invalid();
            var store=KeyStore.getInstance(profile.trustStoreType());store.load(new ByteArrayInputStream(encoded),password);
            if(store.size()==0||store.size()>256)throw invalid();
            var aliases=store.aliases();while(aliases.hasMoreElements()) {
                String alias=aliases.nextElement();if(!store.isCertificateEntry(alias)||!(store.getCertificate(alias)instanceof X509Certificate))throw invalid();
            }
            return store;
        }catch(IOException|GeneralSecurityException|RuntimeException failure){throw invalid();}
        finally{if(password!=null)Arrays.fill(password,'\0');if(encoded!=null)Arrays.fill(encoded,(byte)0);}
    }
    private static IOException invalid(){return new IOException("TCPS güven deposu açılamadı veya güven sertifikası koşulları sağlanmadı.");}
}
