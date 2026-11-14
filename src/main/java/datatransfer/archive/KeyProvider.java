package datatransfer.archive;

import java.security.GeneralSecurityException;
import java.security.interfaces.*;

/**
 * Oracle Data Transfer anahtarlarını paket içeriğine güvenmeden yerel yetkili kayıttan seçer.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public interface KeyProvider {
    /** İzin verilen alıcının açık anahtarını bulur. */
    RecipientKey recipient(String id)throws GeneralSecurityException;
    /** İmzalama yetkisi bulunan gönderenin özel anahtarını bulur. */
    SigningKey signing(String id)throws GeneralSecurityException;
    /** Yerel alıcının çözme anahtarını bulur. Bilinmeyen kimliği reddeder. */
    RSAPrivateKey recipientPrivate(String id)throws GeneralSecurityException;
    /** Önceden güvenilmiş gönderenin doğrulama anahtarını bulur. Bilinmeyen kimliği reddeder. */
    RSAPublicKey trustedSigner(String id)throws GeneralSecurityException;
}
