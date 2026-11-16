package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;

/**
 * Oracle Data Transfer komut satırını doğrular ve desteklenen operatör servislerine yönlendirir.
 * Sonuç ve hata raporlarına ham istisna veya argüman taşımaz. Açık ayrıntı ayrı konsol isteği gerektirir.
 * Çıkış kodunu çağıran sürece bildirir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class Main {
    private Main(){}
    /** UTF-8 çıktı kanallarını açar ve komut sonucunu işletim sistemine verir. */
    public static void main(String[] arguments) {
        var out=new PrintWriter(new OutputStreamWriter(System.out,StandardCharsets.UTF_8),true);
        var err=new PrintWriter(new OutputStreamWriter(System.err,StandardCharsets.UTF_8),true);
        var console=System.console();
        System.exit(execute(arguments,out,err,System::getenv,reference->{
            if(console==null)throw new IOException();return console.readPassword("Gizli değer (%s): ",reference);
        },InteractiveDecisionConsole.systemTerminal(console)));
    }
    static int execute(String[] arguments,PrintWriter out,PrintWriter err,Function<String,String> environment,OperatorCredentials.PasswordPrompt prompt) {
        return execute(arguments,out,err,environment,prompt,null);
    }
    static int execute(String[] arguments,PrintWriter out,PrintWriter err,Function<String,String> environment,OperatorCredentials.PasswordPrompt prompt,InteractiveDecisionConsole.Terminal terminal) {
        try {
            if(arguments!=null&&Arrays.equals(arguments,new String[]{"--help"})) {
                out.println("""
                    Oracle Data Transfer
                    inspect --config FILE --profile FILE --side source|target
                    export --config FILE --profile FILE --output FILE
                    verify --config FILE --package FILE
                    review-triggers --config FILE --package FILE
                    preview --config FILE --package FILE --output FILE [--approved-triggers FILE]
                    report --config FILE --preview FILE
                    report --config FILE --journal FILE
                    decide --config FILE --package FILE --preview FILE --choices FILE --output FILE
                    decide --config FILE --package FILE --preview FILE --interactive true --revision NUMBER --output FILE
                    apply --config FILE --package FILE --plan FILE --confirm-plan SHA256
                    apply --config FILE --package FILE --plan FILE --confirm-plan SHA256 --mode sqlplus|sqlcl --client FILE
                    render-sql --config FILE --package FILE --plan FILE --confirm-plan SHA256 --allow-plaintext true
                    reconcile --config FILE --journal FILE
                    cleanup --config FILE --runs UUID[,UUID] [--confirm-cleanup SHA256]
                    """);return 0;
            }
            Arguments input;OperatorConfig config;
            try{input=parse(arguments);config=new OperatorConfigLoader().read(Path.of(input.options().get("--config")));}
            catch(IOException|RuntimeException failure){err.println("VALIDATION_FAILED: Komut seçenekleri veya operatör ayarı geçersiz.");return 2;}
            var commands=new TransferCommands(config,new OperatorCredentials(config.secretEnvironment(),environment,prompt),terminal);
            var result=commands.execute(input.command(),input.options());
            out.println(new ObjectMapper().writeValueAsString(result.report()));return result.exitCode();
        }catch(TransferCommands.InputRejected|datatransfer.decision.PlanValidationException failure){err.println("VALIDATION_FAILED: Girdi doğrulanamadı veya işlem koşulları karşılanmadı.");return 2;}
        catch(java.sql.SQLException failure){err.println("ORACLE_FAILED: İşlem tamamlanamadı. Oracle kodu: "+failure.getErrorCode());return 3;}
        catch(IOException|java.security.GeneralSecurityException|RuntimeException failure){err.println("OPERATION_FAILED: İşlem tamamlanamadı. Dosya, anahtar ve erişim koşullarını kontrol edin.");return 3;}
        finally{out.flush();err.flush();}
    }
    private static Arguments parse(String[] values) {
        if(values==null||values.length<1||values.length>31)throw new IllegalArgumentException();
        var required=switch(values[0]) {
            case "inspect"->Set.of("--config","--profile","--side");
            case "export"->Set.of("--config","--profile","--output");
            case "verify","review-triggers"->Set.of("--config","--package");
            case "preview"->Arrays.asList(values).contains("--approved-triggers")?Set.of("--config","--package","--output","--approved-triggers"):Set.of("--config","--package","--output");
            case "report"->Set.of("--config",Arrays.asList(values).contains("--journal")?"--journal":"--preview");
            case "decide"->Arrays.asList(values).contains("--interactive")?Set.of("--config","--package","--preview","--interactive","--revision","--output"):Set.of("--config","--package","--preview","--choices","--output");
            case "apply"->applyOptions(values);
            case "render-sql"->Set.of("--config","--package","--plan","--confirm-plan","--allow-plaintext");
            case "reconcile"->Set.of("--config","--journal");
            case "cleanup"->Arrays.asList(values).contains("--confirm-cleanup")?Set.of("--config","--runs","--confirm-cleanup"):Set.of("--config","--runs");
            default->throw new IllegalArgumentException();
        };
        if(values.length!=required.size()*2+1)throw new IllegalArgumentException();var options=new LinkedHashMap<String,String>();
        for(int index=1;index<values.length;index+=2) {
            String name=values[index],value=values[index+1];
            if(!required.contains(name)||value==null||value.isBlank()||value.length()>4096||value.chars().anyMatch(Character::isISOControl)||options.putIfAbsent(name,value)!=null)throw new IllegalArgumentException();
        }
        if(!options.keySet().equals(required)||values[0].equals("inspect")&&!Set.of("source","target").contains(options.get("--side")))throw new IllegalArgumentException();
        if(values[0].equals("apply")) {
            String mode=options.getOrDefault("--mode","jdbc");
            if(!Set.of("jdbc","sqlplus","sqlcl").contains(mode)||mode.equals("jdbc")==options.containsKey("--client"))throw new IllegalArgumentException();
        }
        if(options.containsKey("--interactive")&&(!options.get("--interactive").equals("true")||!options.get("--revision").matches("[1-9][0-9]{0,17}")))throw new IllegalArgumentException();
        if(options.containsKey("--allow-plaintext")&&!options.get("--allow-plaintext").equals("true"))throw new IllegalArgumentException();
        return new Arguments(values[0],Map.copyOf(options));
    }
    private static Set<String> applyOptions(String[] values) {
        var names=new HashSet<>(Set.of("--config","--package","--plan","--confirm-plan"));
        for(int index=1;index<values.length;index+=2)if("--mode".equals(values[index])||"--client".equals(values[index]))names.add(values[index]);
        if(names.contains("--client")&&!names.contains("--mode"))throw new IllegalArgumentException();return names;
    }
    /**
     * Doğrulanmış komut adını ve yalnız izin verilen dosya seçeneklerini taşır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Arguments(String command,Map<String,String> options){}
}
