package datatransfer.model;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import java.nio.file.Path;
import java.util.Set;

/**
 * Oracle Data Transfer TCPS oturumunun özel güven deposunu ve parola referansını tanımlar.
 * Parola içermez. Yalnız JKS ve PKCS12 dosyaları kabul edilir.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
public record TlsProfile(@JsonSerialize(using=ToStringSerializer.class) Path trustStore,String trustStoreType,String passwordRef) {
    public TlsProfile {
        if(trustStore==null||!trustStore.isAbsolute()||trustStore.toString().chars().anyMatch(Character::isISOControl)
            ||trustStoreType==null||!Set.of("JKS","PKCS12").contains(trustStoreType)||passwordRef==null||!passwordRef.matches("[A-Za-z0-9._-]{1,128}"))
            throw new IllegalArgumentException("TCPS güven deposu yolu, türü veya sır referansı geçersiz.");
    }
    @Override public String toString(){return "TlsProfile[trustStoreType="+trustStoreType+", details=<redacted>]";}
}
