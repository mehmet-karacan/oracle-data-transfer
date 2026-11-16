package datatransfer.sqlclient;

import datatransfer.model.OracleTransport;
import datatransfer.recovery.OperatorWorkspace;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Oracle Data Transfer CLI testinin ürettiği dosyayı kendi klasöründen göreli SQLPlus veya SQLcl @ komutuyla çalıştırır.
 * Testin açık commit veya rollback kararını ayrıca gönderir. Sırları argümana, dosyaya veya çıktıya taşımaz.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
public final class NativeSqlFileSession {
    private NativeSqlFileSession(){}
    /** Her çağrıda yeni özel oturum açar. Dosya bittiğinde verilen kararı aynı oturumda uygular ve çıkışı doğrular. */
    public static void runFileCommand(ClientExecutable.Kind kind,Path script,Path directory,boolean commit)throws Exception {
        String file=script.toAbsolutePath().normalize().toString();
        if(!Files.isRegularFile(script,LinkOption.NOFOLLOW_LINKS)||file.chars().anyMatch(c->c=='"'||Character.isISOControl(c)))throw new IOException("Kabul SQL dosya yolu geçersiz.");
        var client=SqlClientTestSupport.client(kind);client.verifyUnchanged();var profile=SqlClientTestSupport.profile();
        Path parent=OperatorWorkspace.openOrCreate(directory.resolve("manual-clients")).clients();Path workspace=Files.createDirectory(parent.resolve("client-"+UUID.randomUUID()));
        Files.writeString(workspace.resolve("sqlnet.ora"),"SQLNET.ENCRYPTION_CLIENT=REQUIRED\nSQLNET.ENCRYPTION_TYPES_CLIENT=(AES256)\nSQLNET.CRYPTO_CHECKSUM_CLIENT=REQUIRED\nSQLNET.CRYPTO_CHECKSUM_TYPES_CLIENT=(SHA256)\nSSL_SERVER_DN_MATCH=YES\n",StandardCharsets.US_ASCII,StandardOpenOption.CREATE_NEW);
        var arguments=new ArrayList<>(List.of(client.path().toString(),"-L"));if(kind==ClientExecutable.Kind.SQLPLUS)arguments.add("-S");
        arguments.addAll(List.of("-R","1"));if(kind==ClientExecutable.Kind.SQLCL)arguments.addAll(List.of("-nohistory","-noupdates","-home",workspace.toString()));arguments.add("/nolog");
        var builder=new ProcessBuilder(arguments).directory(script.toAbsolutePath().normalize().getParent().toFile()).redirectErrorStream(true);ClientExecutable.configureJava(builder);
        var environment=builder.environment();environment.put("SQLPATH",workspace.toString());environment.put("ORACLE_PATH",workspace.toString());environment.put("TNS_ADMIN",workspace.toString());environment.put("NLS_LANG","AMERICAN_AMERICA.AL32UTF8");
        String launcher=System.getProperty("odt.test.launcher");
        if(launcher!=null) {
            Path runtime=Path.of(launcher).toAbsolutePath().normalize().getParent().resolve("runtime");
            if(!Files.isRegularFile(runtime.resolve("bin/java.exe")))throw new IOException("Kabul paketinin Java çalışma zamanı eksik.");
            environment.put("JAVA_HOME",runtime.toString());environment.put("PATH",directory.resolve("no-installed-native-java").toString());
        }
        if(kind==ClientExecutable.Kind.SQLCL)environment.put("JAVA_TOOL_OPTIONS","-Duser.home=. -Doracle.net.encryption_client=REQUIRED -Doracle.net.encryption_types_client=(AES256) -Doracle.net.crypto_checksum_client=REQUIRED -Doracle.net.crypto_checksum_types_client=(SHA256) -Doracle.net.ssl_server_dn_match=true");
        var process=builder.start();var output=new SqlClientOutput();var tasks=Executors.newVirtualThreadPerTaskExecutor();char[] password=null;
        tasks.submit(()->{
            try(var reader=new InputStreamReader(process.getInputStream(),StandardCharsets.UTF_8)) {
                char[] buffer=new char[1024];int count;while((count=reader.read(buffer))!=-1)for(int i=0;i<count;i++)output.accept(buffer[i]);
            }catch(IOException failure){output.fail("OUTPUT_IO");}finally{output.accept('\n');output.end();}
        });
        String phase="STARTUP";
        try(var input=new OutputStreamWriter(process.getOutputStream(),StandardCharsets.UTF_8)) {
            if(kind==ClientExecutable.Kind.SQLCL)output.await(true,deadline());
            password=SqlClientTestSupport.password();if(password.length==0)throw new IOException("Kabul kimlik bilgisi eksik.");
            for(char character:password)if(character=='"'||Character.isISOControl(character))throw new IOException("Kabul kimlik bilgisi biçimi desteklenmiyor.");
            String connected=marker();output.expect(connected,null);
            input.write("SET ECHO OFF\nSET DEFINE OFF\nSET VERIFY OFF\nSET FEEDBACK ON\nSET HEADING OFF\nSET PAGESIZE 0\nSET SQLPROMPT \"\"\nSET EXITCOMMIT OFF\nWHENEVER SQLERROR EXIT FAILURE ROLLBACK\nWHENEVER OSERROR EXIT FAILURE ROLLBACK\nCONNECT \""+profile.username()+"\"/\"");
            input.write(password);input.write("\"@"+(profile.transport()==OracleTransport.TCPS?"tcps:":"")+"//"+profile.host()+":"+profile.port()+"/"+profile.serviceName()+"\nSELECT '"+connected+"' FROM DUAL;\n");input.flush();Arrays.fill(password,'\0');password=null;output.await(false,deadline());
            phase="FILE";exchange(input,output,"@\""+script.getFileName()+"\"\n");
            phase="DECISION";exchange(input,output,commit?"COMMIT;\n":"ROLLBACK;\n");
            input.write("EXIT SUCCESS ROLLBACK\n");input.flush();
            if(!process.waitFor(30,TimeUnit.SECONDS)||process.exitValue()!=0)throw new IOException("SQL dosya kabul süreci başarılı bitmedi.");
        }catch(IOException failure) {
            throw new IOException("SQL dosya kabulü: "+phase+", "+(process.isAlive()?"PROCESS_ALIVE":"EXIT_"+process.exitValue())+", "+failure.getMessage());
        }finally {
            if(password!=null)Arrays.fill(password,'\0');if(process.isAlive()){process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();}
            process.getInputStream().close();tasks.shutdownNow();
        }
    }
    private static void exchange(Writer input,SqlClientOutput output,String sql)throws IOException,InterruptedException {
        String marker=marker();output.expect(marker,null);input.write(sql+"SELECT '"+marker+"' FROM DUAL;\n");input.flush();output.await(false,deadline());
    }
    private static String marker(){return "ODT_"+UUID.randomUUID().toString().replace("-","");}
    private static long deadline(){return System.nanoTime()+TimeUnit.SECONDS.toNanos(60);}
}
