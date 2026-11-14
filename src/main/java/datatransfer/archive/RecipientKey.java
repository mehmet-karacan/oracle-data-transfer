package datatransfer.archive;

import java.security.interfaces.RSAPublicKey;

/**
 * Oracle Data Transfer paketini alacak güvenilir yerel kaydın RSA açık anahtarını taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record RecipientKey(String id,RSAPublicKey key) {
    public RecipientKey {
        if(id==null||!id.matches("[A-Za-z0-9_-]{1,128}")||key==null||key.getModulus().bitLength()!=3072)
            throw new IllegalArgumentException("Alıcı kimliği veya RSA 3072 anahtarı geçersiz.");
    }
}
