package datatransfer.archive;

import java.security.*;
import java.security.interfaces.*;

/**
 * Paket testleri için bellekte ayrı alıcı ve gönderen RSA anahtarları üretir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ArchiveTestKeys implements KeyProvider {
    private final KeyPair receiver,sender;
    /** Oracle ve paket testlerinin ortak kullanacağı geçici anahtar çiftlerini oluşturur. */
    public ArchiveTestKeys()throws GeneralSecurityException {
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);receiver=generator.generateKeyPair();sender=generator.generateKeyPair();
    }
    @Override public RecipientKey recipient(String id)throws GeneralSecurityException{require(id,"recipient");return new RecipientKey(id,(RSAPublicKey)receiver.getPublic());}
    @Override public SigningKey signing(String id)throws GeneralSecurityException{require(id,"sender");return new SigningKey(id,(RSAPrivateKey)sender.getPrivate());}
    @Override public RSAPrivateKey recipientPrivate(String id)throws GeneralSecurityException{require(id,"recipient");return (RSAPrivateKey)receiver.getPrivate();}
    @Override public RSAPublicKey trustedSigner(String id)throws GeneralSecurityException{require(id,"sender");return (RSAPublicKey)sender.getPublic();}
    private void require(String actual,String expected)throws GeneralSecurityException{if(!expected.equals(actual))throw new GeneralSecurityException("Test anahtarı yok.");}
}
