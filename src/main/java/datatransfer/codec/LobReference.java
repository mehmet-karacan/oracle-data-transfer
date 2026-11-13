package datatransfer.codec;

/**
 * LOB içeriğinin paket içi kimliğini, UTF-8 veya ikili bayt sayısını ve SHA-256 özetini taşır.
 * characterLength metin için UTF-16 birim sayısıdır. BLOB için -1 kullanılır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record LobReference(String id,long byteLength,long characterLength,String sha256) {
    public LobReference {
        if(id==null||!id.matches("[A-Za-z0-9_-]{1,128}")||byteLength<0||characterLength< -1
            ||sha256==null||!sha256.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("LOB referansı geçersiz.");
    }
}
