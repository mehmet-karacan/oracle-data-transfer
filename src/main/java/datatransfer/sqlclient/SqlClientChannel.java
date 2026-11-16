package datatransfer.sqlclient;

import datatransfer.model.*;
import datatransfer.oracle.CredentialProvider;
import datatransfer.oracle.OracleTlsContext;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/**
 * Oracle Data Transfer SQL istemcisini gizli stdin ve sınırlandırılmış çıktı kanalıyla tek oturumda tutar.
 * SQLcl başlangıç istemini bekler. İşaret veya hata denetimi başarısızsa kanal tekrar kullanılamaz.
 * Kapanış yalnız sahip olunan süreci sonlandırır. Commit yetkisi bu sınıfta bulunmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class SqlClientChannel implements SqlClientConnection {
    private final Process process;private final SqlClientOutput output=new SqlClientOutput();
    private final ExecutorService tasks=Executors.newVirtualThreadPerTaskExecutor();
    private final Writer input;private final Duration timeout;private boolean closed;
    private SqlClientChannel(Process process,Duration timeout) {
        this.process=process;this.timeout=timeout;input=new OutputStreamWriter(process.getOutputStream(),StandardCharsets.UTF_8);
        tasks.submit(()->{
            try(var reader=new InputStreamReader(process.getInputStream(),StandardCharsets.UTF_8)) {
                char[] buffer=new char[1024];int count;while((count=reader.read(buffer))>=0)for(int i=0;i<count;i++)output.accept(buffer[i]);
            } catch(IOException failure){output.fail("OUTPUT_IO");}finally{output.end();}
        });
    }
    static SqlClientChannel open(ClientExecutable client,ConnectionProfile profile,CredentialProvider credentials,Path parent,Duration timeout)throws IOException {
        Objects.requireNonNull(profile);Objects.requireNonNull(credentials);Objects.requireNonNull(timeout);
        if(timeout.isNegative()||timeout.isZero()||timeout.compareTo(Duration.ofMinutes(5))>0)throw new IllegalArgumentException("İstemci yanıt süresi geçersiz.");
        byte[] wallet=profile.tls()==null?null:OracleTlsContext.nativeWallet(profile.tls(),credentials);
        client.verifyUnchanged();var workspace=workspace(parent);
        if(wallet!=null)Files.write(workspace.resolve("cwallet.sso"),wallet,StandardOpenOption.CREATE_NEW);
        String network=profile.transport()==OracleTransport.TCP?
            "SQLNET.ENCRYPTION_CLIENT=REQUIRED\nSQLNET.ENCRYPTION_TYPES_CLIENT=(AES256)\nSQLNET.CRYPTO_CHECKSUM_CLIENT=REQUIRED\nSQLNET.CRYPTO_CHECKSUM_TYPES_CLIENT=(SHA256)\nSSL_SERVER_DN_MATCH=YES\n":
            "SSL_SERVER_DN_MATCH=YES\nSQLNET.WALLET_OVERRIDE=FALSE\n"+(wallet==null?"":"WALLET_LOCATION=(SOURCE=(METHOD=file)(METHOD_DATA=(DIRECTORY=.)))\n");
        Files.writeString(workspace.resolve("sqlnet.ora"),network,StandardCharsets.US_ASCII,StandardOpenOption.CREATE_NEW);
        var arguments=new ArrayList<>(List.of(client.path().toString(),"-L"));
        if(client.kind()==ClientExecutable.Kind.SQLPLUS)arguments.add("-S");
        arguments.addAll(List.of("-R","3"));
        if(client.kind()==ClientExecutable.Kind.SQLCL)arguments.addAll(List.of("-nohistory","-noupdates","-home",workspace.toString()));
        arguments.add("/nolog");
        var builder=new ProcessBuilder(arguments).directory(workspace.toFile()).redirectErrorStream(true);ClientExecutable.configureJava(builder);
        var environment=builder.environment();environment.put("SQLPATH",workspace.toString());environment.put("ORACLE_PATH",workspace.toString());
        environment.put("TNS_ADMIN",workspace.toString());environment.put("NLS_LANG","AMERICAN_AMERICA.AL32UTF8");
        // Windows SQLcl başlatıcısı JAVA_TOOL_OPTIONS içindeki tırnaklı yolu açılıştan önce reddeder.
        // Sürecin özel çalışma klasörü user.home için aynı konumu tırnaksız sağlar.
        if(client.kind()==ClientExecutable.Kind.SQLCL)environment.put("JAVA_TOOL_OPTIONS",profile.transport()==OracleTransport.TCP?
            "-Duser.home=. -Doracle.net.encryption_client=REQUIRED -Doracle.net.encryption_types_client=(AES256) -Doracle.net.crypto_checksum_client=REQUIRED -Doracle.net.crypto_checksum_types_client=(SHA256) -Doracle.net.ssl_server_dn_match=true":
            "-Duser.home=. -Doracle.net.ssl_server_dn_match=true");
        var channel=new SqlClientChannel(builder.start(),timeout);char[] password=null;
        try {
            if(client.kind()==ClientExecutable.Kind.SQLCL)channel.output.await(true,channel.deadline());
            password=credentials.resolve(profile.credentialRef());
            if(password==null||password.length==0||!safeCredential(profile.username())||!safeCredential(new String(password)))throw new IOException("SQL istemcisi kimlik bilgisi biçimini desteklemiyor.");
            String marker="ODT_CONNECTED_"+UUID.randomUUID().toString().replace("-","");
            String script="set echo off\nset define off\nset verify off\n";
            // SQLcl FEEDBACK OFF istemci hatalarını da gizlediği için bu istemcide açık tutulur.
            script+=client.kind()==ClientExecutable.Kind.SQLCL?"set feedback on\n":"set feedback off\nset sqlnumber off\n";
            script+="set heading off\nset pagesize 0\nset linesize 32767\nset serveroutput on size unlimited format wrapped\nset sqlblanklines on\nset sqlprompt \"\"\nset autocommit off\nset exitcommit off\nwhenever sqlerror exit failure rollback\nwhenever oserror exit failure rollback\n";
            if(client.kind()==ClientExecutable.Kind.SQLCL)script+="set history off\n";
            String address=wallet==null?(profile.transport()==OracleTransport.TCPS?"tcps:":"")+"//"+profile.host()+":"+profile.port()+"/"+profile.serviceName():
                "\"(DESCRIPTION=(ADDRESS=(PROTOCOL=TCPS)(HOST="+profile.host()+")(PORT="+profile.port()+"))(CONNECT_DATA=(SERVICE_NAME="+profile.serviceName()+"))(SECURITY=(SSL_SERVER_DN_MATCH=TRUE)(WALLET_LOCATION=.)))\"";
            script+="connect \""+profile.username()+"\"/\""+new String(password)+"\"@"+address+"\nALTER SESSION SET NLS_NCHAR_CONV_EXCP=TRUE;\nALTER SESSION SET NLS_CALENDAR='GREGORIAN';\nSELECT '"+marker+"' FROM DUAL;\n";
            channel.exchange(script,marker);return channel;
        } catch(InterruptedException failure){Thread.currentThread().interrupt();channel.close();throw new IOException("SQL istemcisi başlangıcı kesildi.");}
        catch(IOException|RuntimeException failure){channel.close();throw failure;}
        finally{if(password!=null)Arrays.fill(password,'\0');}
    }
    @Override public synchronized void exchange(String script,String marker)throws IOException {
        read(script,marker,null);
    }
    @Override public synchronized void read(String script,String marker,SqlRowImage image)throws IOException {
        if(closed)throw new IOException("SQL istemcisi kanalı kapalı.");
        if(script==null||script.length()>1024*1024||script.getBytes(StandardCharsets.UTF_8).length>1024*1024)throw new IOException("SQL komut boyutu sınırı aşıldı.");
        long deadline=deadline();output.expect(marker,image);
        var write=tasks.submit(()->{input.write(script.replace("\r\n","\n").replace("\n",System.lineSeparator()));input.flush();return null;});
        try {
            write.get(Math.max(1,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);output.await(false,deadline);output.requireHealthy();
        } catch(InterruptedException failure){Thread.currentThread().interrupt();output.fail("INTERRUPTED");close();throw new IOException("SQL istemcisi işlemi kesildi.");}
        catch(ExecutionException|TimeoutException failure){output.fail("INPUT_IO");close();throw new IOException("SQL istemcisine komut iletilemedi.");}
        catch(IOException failure){close();throw failure;}
    }
    private long deadline(){return System.nanoTime()+timeout.toNanos();}
    private static boolean safeCredential(String value){return !value.isEmpty()&&value.length()<=1024&&value.chars().noneMatch(c->c=='"'||Character.isISOControl(c));}
    private static Path workspace(Path parent)throws IOException {
        parent=parent.toAbsolutePath().normalize();
        if(!Files.isDirectory(parent,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(parent))throw new IOException("İstemci çalışma üst klasörü geçerli değil.");
        Path path=Files.createDirectory(parent.resolve("client-"+UUID.randomUUID()));
        var acl=Files.getFileAttributeView(path,AclFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);
        if(acl!=null)acl.setAcl(List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(Files.getOwner(path,LinkOption.NOFOLLOW_LINKS))
            .setPermissions(EnumSet.allOf(AclEntryPermission.class)).setFlags(AclEntryFlag.FILE_INHERIT,AclEntryFlag.DIRECTORY_INHERIT).build()));
        else if(Files.getFileAttributeView(path,PosixFileAttributeView.class,LinkOption.NOFOLLOW_LINKS)!=null)Files.setPosixFilePermissions(path,PosixFilePermissions.fromString("rwx------"));
        else throw new IOException("İstemci klasörünün özel erişimi ayarlanamadı.");
        return path;
    }
    /** Kanal kapanınca açık hedef transaction istemci bağlantısıyla birlikte sonlandırılır. Yeniden çalıştırma yapılmaz. */
    @Override public synchronized void close() {
        if(closed)return;closed=true;ClientExecutable.terminate(process);
        try{input.close();}catch(IOException ignored){}tasks.shutdownNow();
    }
    @Override public String toString(){return "SqlClientChannel[details=<redacted>]";}
}
