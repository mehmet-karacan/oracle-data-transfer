package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import datatransfer.model.*;
import java.io.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer canlı komut testlerine geçici anahtar depoları ve yerel sır eşlemesi sağlar.
 * Anahtar parolası her fixture için üretilir. Gerçek bağlantı sırları yalnız test sürecinde tutulur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class OperatorTestEnvironment implements AutoCloseable {
    final Path config,operatorStore,workspace;
    final String password=UUID.randomUUID().toString();
    private final Map<String,String> secrets=new HashMap<>();
    private final Path directory;
    OperatorTestEnvironment(Path directory)throws Exception {
        this.directory=directory;var json=new ObjectMapper();workspace=directory.resolve("workspace");
        Path packageStore=directory.resolve("package.p12");operatorStore=directory.resolve("operator.p12");
        createKeys(packageStore,"recipient","sender");createKeys(operatorStore,"operator","operator-signer");
        var local=new Properties();try(var input=Files.newBufferedReader(Path.of(".local/credentials.env"))){local.load(input);}
        var connection=new ConnectionProfile(local.getProperty("ORACLE_HOST"),Integer.parseInt(local.getProperty("ORACLE_PORT")),local.getProperty("ORACLE_SERVICE_NAME"),local.getProperty("ORACLE_USER"),"database",OracleTransport.TCP);
        secrets.put("ODT_TEST_DATABASE_PASSWORD",local.getProperty("ORACLE_PASSWORD"));secrets.put("ODT_TEST_KEY_PASSWORD",password);local.clear();
        var settings=new OperatorConfig(1,workspace,connection,connection,new OperatorConfig.KeyStoreSettings(packageStore,"keys","recipient","sender"),
            new OperatorConfig.KeyStoreSettings(operatorStore,"operator-keys","operator","operator-signer"),Map.of("database","ODT_TEST_DATABASE_PASSWORD","keys","ODT_TEST_KEY_PASSWORD","operator-keys","ODT_TEST_KEY_PASSWORD"));
        var document=(ObjectNode)json.valueToTree(settings);document.put("workspace",workspace.toString());
        ((ObjectNode)document.get("packageKeys")).put("path",packageStore.toString());((ObjectNode)document.get("operatorKeys")).put("path",operatorStore.toString());
        config=directory.resolve("operator.json");json.writeValue(config.toFile(),document);
    }
    Result run(boolean database,String... arguments)throws Exception {
        String launcher=System.getProperty("odt.test.launcher");if(launcher!=null)return runPortable(Path.of(launcher),database,arguments);
        var out=new StringWriter();var err=new StringWriter();
        int code=Main.execute(arguments,new PrintWriter(out),new PrintWriter(err),name->!database&&name.equals("ODT_TEST_DATABASE_PASSWORD")?null:secrets.get(name),ref->{throw new IOException("unexpected-secret-prompt");});
        String combined=out.toString()+err;assertFalse(combined.contains(password));assertFalse(combined.contains("\"password\""));assertFalse(err.toString().contains(secrets.get("ODT_TEST_DATABASE_PASSWORD")));assertFalse(combined.contains("unexpected-secret-prompt"));
        return new Result(code,out.toString(),err.toString());
    }
    Result interactive(InteractiveDecisionConsole.Terminal terminal,String... arguments)throws Exception {
        var out=new StringWriter();var err=new StringWriter();
        int code=Main.execute(arguments,new PrintWriter(out),new PrintWriter(err),name->name.equals("ODT_TEST_DATABASE_PASSWORD")?null:secrets.get(name),ref->{throw new IOException();},terminal);
        assertFalse((out.toString()+err).contains(password));return new Result(code,out.toString(),err.toString());
    }
    int consoleProcess(Path launcher,String...arguments)throws Exception {
        String command="\"\""+launcher+"\" "+Arrays.stream(arguments).map(value->"\""+value+"\"").collect(java.util.stream.Collectors.joining(" "))+"\"";
        var builder=new ProcessBuilder(Path.of(System.getenv("SystemRoot"),"System32","cmd.exe").toString(),"/d","/s","/c",command).inheritIO();
        builder.environment().remove("ODT_TEST_DATABASE_PASSWORD");secrets.forEach((name,value)->{if(!name.equals("ODT_TEST_DATABASE_PASSWORD"))builder.environment().put(name,value);});
        builder.environment().put("PATH",directory.resolve("missing-path").toString());builder.environment().put("JAVA_HOME",directory.resolve("missing-java").toString());
        var process=builder.start();try {
            if(!process.waitFor(300,TimeUnit.SECONDS)){process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();throw new IOException("Konsol kabul süresi aşıldı.");}return process.exitValue();
        }finally{if(process.isAlive()){process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();}}
    }
    Result runPortable(Path launcher,boolean database,String... arguments)throws Exception {
        return runPortable(launcher,directory,secrets,database,arguments);
    }
    /** Fiziksel kesinti testi için paket Java'sını yerel paylaşımlı bellek hata ayıklayıcısına bağlar. TCP açmaz. */
    Process startInstrumented(Path distribution,String address,String...arguments)throws IOException {
        if(address==null||!address.matches("ODT_CUT_[0-9a-f]{32}"))throw new IOException("Kabul hata ayıklama adresi geçersiz.");
        Path root=distribution.toAbsolutePath().normalize(),java=root.resolve("runtime/bin/java.exe");if(!Files.isRegularFile(java))throw new IOException("Kabul runtime dosyası eksik.");
        var command=new ArrayList<>(List.of(java.toString(),"-agentlib:jdwp=transport=dt_shmem,server=n,suspend=y,address="+address+",timeout=15000","-cp",root.resolve("lib")+File.separator+"*","datatransfer.cli.Main"));command.addAll(List.of(arguments));
        var builder=new ProcessBuilder(command).directory(directory.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        var environment=builder.environment();for(String name:List.of("JAVA_TOOL_OPTIONS","_JAVA_OPTIONS","JDK_JAVA_OPTIONS","JAVA_OPTS"))environment.remove(name);
        environment.put("PATH",directory.resolve("no-installed-debug-java").toString());environment.put("JAVA_HOME",directory.resolve("missing-debug-java-home").toString());secrets.forEach(environment::put);return builder.start();
    }
    static Result runPortable(Path launcher,Path directory,Map<String,String> secrets,boolean database,String... arguments)throws Exception {
        String password=secrets.get("ODT_TEST_KEY_PASSWORD");
        String command="\"\""+launcher+"\" "+Arrays.stream(arguments).map(value->"\""+value+"\"").collect(java.util.stream.Collectors.joining(" "))+"\"";
        var builder=new ProcessBuilder(Path.of(System.getenv("SystemRoot"),"System32","cmd.exe").toString(),"/d","/s","/c",command).directory(directory.toFile());
        var environment=builder.environment();environment.put("PATH",directory.resolve("no-installed-java").toString());environment.put("JAVA_HOME",directory.resolve("missing-java-home").toString());
        environment.put("JAVA_TOOL_OPTIONS","-XX:ODTInvalidInheritedOption=1");environment.put("_JAVA_OPTIONS","-XX:ODTInvalidInheritedOption=1");environment.put("JDK_JAVA_OPTIONS","-XX:ODTInvalidInheritedOption=1");
        if(!database)environment.remove("ODT_TEST_DATABASE_PASSWORD");
        secrets.forEach((name,value)->{if(database||!name.equals("ODT_TEST_DATABASE_PASSWORD"))environment.put(name,value);else environment.remove(name);});
        var process=builder.start();
        try(var readers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var output=readers.submit(()->process.getInputStream().readNBytes(65537));var error=readers.submit(()->process.getErrorStream().readNBytes(65537));
            if(!process.waitFor(60,TimeUnit.SECONDS)){process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();fail("Taşınabilir komut süresi aşıldı.");}
            byte[] stdout=output.get(5,TimeUnit.SECONDS),stderr=error.get(5,TimeUnit.SECONDS);assertTrue(stdout.length<=65536);assertTrue(stderr.length<=65536);
            String out=new String(stdout,java.nio.charset.StandardCharsets.UTF_8),err=new String(stderr,java.nio.charset.StandardCharsets.UTF_8);assertFalse((out+err).contains(password));
            if(secrets.containsKey("ODT_TEST_DATABASE_PASSWORD"))assertFalse(err.contains(secrets.get("ODT_TEST_DATABASE_PASSWORD")));assertFalse((out+err).contains("ODTInvalidInheritedOption"));
            return new Result(process.exitValue(),out,err);
        }finally{if(process.isAlive()){process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();}}
    }
    private void createKeys(Path destination,String recipient,String signer)throws Exception {
        generate("recipient."+recipient,destination);generate("signing."+signer,destination);
        var keys=KeyStore.getInstance("PKCS12");try(var input=Files.newInputStream(destination)){keys.load(input,password.toCharArray());}
        keys.setCertificateEntry("trusted."+signer,keys.getCertificate("signing."+signer));try(var output=Files.newOutputStream(destination)){keys.store(output,password.toCharArray());}
    }
    private void generate(String alias,Path destination)throws Exception {
        String executable=System.getProperty("os.name").startsWith("Windows")?"keytool.exe":"keytool";
        var command=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",executable).toString(),"-genkeypair","-alias",alias,"-keyalg","RSA","-keysize","3072","-sigalg","SHA256withRSA","-dname","CN=ODT Operator Test","-validity","1","-storetype","PKCS12","-keystore",destination.toString(),"-storepass:env","ODT_TEST_STOREPASS","-keypass:env","ODT_TEST_STOREPASS");
        command.environment().put("ODT_TEST_STOREPASS",password);command.redirectErrorStream(true);command.redirectOutput(directory.resolve("keytool.log").toFile());
        var process=command.start();if(!process.waitFor(30,TimeUnit.SECONDS)){process.destroyForcibly();fail("Test anahtar üretimi süresi aşıldı.");}assertEquals(0,process.exitValue());
    }
    @Override public void close(){secrets.clear();}
    /**
     * Komutun denetlenmiş çıkış kodunu ve iki çıktı kanalını test doğrulamasına taşır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record Result(int code,String output,String error){}
}
