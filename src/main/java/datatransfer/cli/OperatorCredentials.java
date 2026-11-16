package datatransfer.cli;

import datatransfer.oracle.CredentialProvider;
import java.io.IOException;
import java.util.*;
import java.util.function.Function;

/**
 * Oracle Data Transfer sırlarını açık ortam eşlemesinden veya gizli konsol girişinden çözer.
 * Her çağrıda temizliği çağırana ait yeni parola dizisi verir. Geliştirme kimlik dosyasını kendiliğinden okumaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OperatorCredentials implements CredentialProvider {
    private final Map<String,String> references;
    private final Function<String,String> environment;
    private final PasswordPrompt prompt;

    /** İşletim sistemi ortamını ve varsa parolayı ekranda göstermeyen Java konsolunu kullanır. */
    public OperatorCredentials(OperatorConfig config){this(config.secretEnvironment(),System::getenv,reference->{
        var console=System.console();if(console==null)throw new IOException();return console.readPassword("Gizli değer (%s): ",reference);
    });}
    OperatorCredentials(Map<String,String> references,Function<String,String> environment,PasswordPrompt prompt) {
        this.references=Map.copyOf(references);this.environment=Objects.requireNonNull(environment);this.prompt=Objects.requireNonNull(prompt);
        for(var entry:this.references.entrySet())if(!OperatorConfig.reference(entry.getKey())||!entry.getValue().matches("[A-Za-z_][A-Za-z0-9_]{0,127}"))throw new IllegalArgumentException("Sır kaynağı eşlemesi geçersiz.");
    }
    /** Eksik açık ortam eşlemesinde konsola düşmez. Ham kaynak hatasını veya gizli değeri dışarı taşımaz. */
    @Override public char[] resolve(String reference)throws IOException {
        char[] value=null;
        try {
            if(!OperatorConfig.reference(reference))throw new IOException();
            String variable=references.get(reference);
            if(variable!=null){String text=environment.apply(variable);if(text!=null)value=text.toCharArray();}
            else value=prompt.read(reference);
            if(value==null||value.length==0||value.length>4096)throw new IOException();
            return value.clone();
        }catch(IOException|RuntimeException failure){throw new IOException("Gizli değer alınamadı. Açık ortam eşlemesini veya gizli konsol girişini kontrol edin.");}
        finally{if(value!=null)Arrays.fill(value,'\0');}
    }
    @Override public String toString(){return "OperatorCredentials[details=<redacted>]";}

    /**
     * Parolayı konsoldan alan sınırı tanımlar. Dönen dizi çözümleyici tarafından temizlenir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    @FunctionalInterface interface PasswordPrompt {char[] read(String reference)throws IOException;}
}
