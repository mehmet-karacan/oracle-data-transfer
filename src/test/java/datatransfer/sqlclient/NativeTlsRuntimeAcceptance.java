package datatransfer.sqlclient;

import datatransfer.oracle.OracleTlsContext;
import java.nio.file.*;

/**
 * Oracle Data Transfer paketinin kendi Java ve üretim JAR dosyalarıyla gerçek native TLS kontrollerini çalıştırır.
 * Test sınıfları ve JUnit yalnız kabul aracına aittir. Hedef Oracle bağlantısı açmaz.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
public final class NativeTlsRuntimeAcceptance {
    private NativeTlsRuntimeAcceptance(){}
    /** Paket kökünü alır. Yanlış runtime veya üretim sınıfı kaynağında ve başarısız kontrolde kod 2 ile çıkar. */
    public static void main(String[] args) {
        try {
            if(args.length!=1)throw new IllegalArgumentException();Path root=Path.of(args[0]).toRealPath();
            if(!Path.of(System.getProperty("java.home")).toRealPath().equals(root.resolve("runtime").toRealPath()))throw new IllegalStateException();
            requireJar(OracleTlsContext.class,root.resolve("lib/oracle-data-transfer.jar"));
            requireJar(oracle.security.pki.OracleWallet.class,root.resolve("lib/oraclepki-23.26.4.0.0.jar"));
            requireJar(oracle.jdbc.OracleDriver.class,root.resolve("lib/ojdbc17-23.26.4.0.0.jar"));
            SqlClientTlsIT.directory=Files.createDirectory(Path.of(".local","native-tls-runtime-"+java.util.UUID.randomUUID()).toAbsolutePath());
            var checks=new SqlClientTlsIT();checks.certificates();
            for(var kind:ClientExecutable.Kind.values()) {
                checks.appliesOnlySelectedTrustWithRealClient(kind);
                checks.rejectsInvalidStoreBeforeDatabaseSecretWorkspaceOrNetwork(kind);
            }
            System.out.println("NATIVE_TLS_RUNTIME_ACCEPTANCE_OK");
        }catch(Throwable failure){System.err.println("NATIVE_TLS_RUNTIME_ACCEPTANCE_FAILED");System.exit(2);}
    }
    private static void requireJar(Class<?> type,Path expected)throws Exception {
        Path actual=Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
        if(!actual.equals(expected.toRealPath()))throw new IllegalStateException();
    }
}
