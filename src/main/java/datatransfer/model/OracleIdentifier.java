package datatransfer.model;

import java.nio.charset.StandardCharsets;

/**
 * Oracle Data Transfer nesne adlarını değiştirmeden doğrular ve SQL içinde tırnaklar.
 * UTF-8 uzunluk sınırı uygular. Denetim karakterlerini ve çift tırnağı kabul etmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleIdentifier {
    private OracleIdentifier() {}

    /** Sözlükteki tam adı denetler. Büyük küçük harf dönüşümü yapmaz. */
    public static boolean valid(String name) {
        return name != null && !name.isEmpty() && name.getBytes(StandardCharsets.UTF_8).length <= 128
            && name.codePoints().noneMatch(c -> Character.isISOControl(c) || c == '"' || (c >= 0xD800 && c <= 0xDFFF));
    }

    /** Geçerli adı tek bir SQL tanımlayıcısı olarak döndürür. Geçersiz adda hata verir. */
    public static String quote(String name) {
        if (!valid(name)) throw new IllegalArgumentException("Oracle nesne adı geçersiz.");
        return "\"" + name + "\"";
    }
}
