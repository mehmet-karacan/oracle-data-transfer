package datatransfer.sqlclient;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/**
 * Oracle Data Transfer için açıkça seçilmiş SQL istemcisinin gerçek sürümünü ve çalıştırılabilir dosya özetini doğrular.
 * Dosya özeti sonraki süreç başlangıcında tekrar denetlenir. İstemci dağıtımı operatörün güvenilir kurulumudur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ClientExecutable {
    /**
     * Oracle Data Transfer tarafından ayrı başlangıç seçenekleriyle yönetilen iki istemciyi belirtir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public enum Kind {SQLPLUS,SQLCL}
    private final Path path;private final Kind kind;private final String version,sha256;
    private ClientExecutable(Path path,Kind kind,String version,String sha256){this.path=path;this.kind=kind;this.version=version;this.sha256=sha256;}
    /** Sürüm komutunu bağlantı bilgisi olmadan çalıştırır. Ham süreç çıktısını hata metnine taşımaz. */
    public static ClientExecutable inspect(Path path,Kind kind)throws IOException {
        Objects.requireNonNull(kind);path=Objects.requireNonNull(path).toAbsolutePath().normalize();
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(path))throw new IOException("İstemci dosyası geçerli değil.");
        String hash=hash(path);Process process=null;var tasks=Executors.newVirtualThreadPerTaskExecutor();
        try {
            var builder=new ProcessBuilder(path.toString(),kind==Kind.SQLPLUS?"-v":"-version").redirectErrorStream(true);configureJava(builder);
            process=builder.start();var running=process;
            var output=tasks.submit(()->{try(var stream=running.getInputStream()){return stream.readNBytes(32769);}});
            byte[] bytes=output.get(20,TimeUnit.SECONDS);
            if(bytes.length>32768||!process.waitFor(5,TimeUnit.SECONDS)||process.exitValue()!=0)throw new IOException("İstemci sürüm sorgusu başarısız.");
            String text=new String(bytes,StandardCharsets.UTF_8);
            if(!text.contains(kind==Kind.SQLPLUS?"SQL*Plus":"SQLcl"))throw new IOException("İstemci türü doğrulanamadı.");
            var matcher=Pattern.compile("(?:Version|Release)\\s+([0-9]+(?:\\.[0-9]+){1,5})").matcher(text);String version=null;
            while(matcher.find())version=matcher.group(1);
            if(version==null||!hash.equals(hash(path)))throw new IOException("İstemci sürümü veya dosyası doğrulanamadı.");
            return new ClientExecutable(path,kind,version,hash);
        } catch(InterruptedException failure){Thread.currentThread().interrupt();throw new IOException("İstemci sürüm denetimi kesildi.");}
        catch(ExecutionException|TimeoutException failure){throw new IOException("İstemci sürüm sorgusu tamamlanamadı.");}
        finally {if(process!=null)terminate(process);tasks.shutdownNow();}
    }
    /** Başlangıçta doğrulanan dosyanın değişmediğini denetler. */
    public void verifyUnchanged()throws IOException {if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||!sha256.equals(hash(path)))throw new IOException("Doğrulanan istemci dosyası değişti.");}
    public Path path(){return path;}
    public Kind kind(){return kind;}
    public String version(){return version;}
    static void configureJava(ProcessBuilder builder) {
        var environment=builder.environment();environment.put("JAVA_HOME",System.getProperty("java.home"));
        environment.remove("JAVA_TOOL_OPTIONS");environment.remove("_JAVA_OPTIONS");environment.remove("JDK_JAVA_OPTIONS");environment.remove("JAVA_OPTS");
    }
    static void terminate(Process process) {
        var descendants=process.descendants().toList();descendants.reversed().forEach(child->{if(child.isAlive())child.destroyForcibly();});
        if(process.isAlive())process.destroyForcibly();
        try{process.waitFor(5,TimeUnit.SECONDS);}catch(InterruptedException failure){Thread.currentThread().interrupt();}
    }
    private static String hash(Path path)throws IOException {
        try(var stream=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
            var digest=MessageDigest.getInstance("SHA-256");byte[] buffer=new byte[65536];int count;
            while((count=stream.read(buffer))>=0)digest.update(buffer,0,count);return HexFormat.of().formatHex(digest.digest());
        } catch(NoSuchAlgorithmException failure){throw new IllegalStateException(failure);}
    }
    @Override public String toString(){return "ClientExecutable[kind="+kind+", version="+version+"]";}
}
