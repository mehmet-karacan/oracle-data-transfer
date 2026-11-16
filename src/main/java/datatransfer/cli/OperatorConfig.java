package datatransfer.cli;

import datatransfer.model.ConnectionProfile;
import java.nio.file.Path;
import java.util.*;

/**
 * Oracle Data Transfer operatörünün bağlantılarını, yerel dosya konumlarını ve sır referanslarını taşır.
 * Parola veya özel anahtar içermez. Dosya ve bağlantı açmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record OperatorConfig(int formatVersion,Path workspace,ConnectionProfile source,ConnectionProfile target,
        KeyStoreSettings packageKeys,KeyStoreSettings operatorKeys,Map<String,String> secretEnvironment) {
    public OperatorConfig {
        if(formatVersion!=1||workspace==null||!workspace.isAbsolute())throw invalid();
        Objects.requireNonNull(source);Objects.requireNonNull(target);Objects.requireNonNull(packageKeys);Objects.requireNonNull(operatorKeys);
        secretEnvironment=Map.copyOf(secretEnvironment);
        for(var entry:secretEnvironment.entrySet())if(!reference(entry.getKey())||!entry.getValue().matches("[A-Za-z_][A-Za-z0-9_]{0,127}"))throw invalid();
    }
    static boolean reference(String value){return value!=null&&value.matches("[A-Za-z0-9._-]{1,128}");}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Operatör ayarı sürümü, dosya konumu veya sır referansı geçersiz.");}
    @Override public String toString(){return "OperatorConfig[formatVersion="+formatVersion+", details=<redacted>]";}

    /**
     * Parola korumalı PKCS12 dosyasını ve kullanılacak anahtar rollerinin kimliklerini belirtir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public record KeyStoreSettings(Path path,String passwordRef,String recipientId,String signingId) {
        public KeyStoreSettings {
            if(path==null||!path.isAbsolute()||!reference(passwordRef)||recipientId==null||!recipientId.matches("[a-z0-9_-]{1,128}")
                    ||signingId==null||!signingId.matches("[a-z0-9_-]{1,128}"))throw invalid();
        }
        @Override public String toString(){return "KeyStoreSettings[details=<redacted>]";}
    }
}
