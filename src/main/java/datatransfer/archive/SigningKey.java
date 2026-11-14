package datatransfer.archive;

import java.security.interfaces.RSAPrivateKey;

/**
 * Oracle Data Transfer manifestini imzalayan yerel gönderenin özel anahtarını taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record SigningKey(String id,RSAPrivateKey key) {
    public SigningKey {
        if(id==null||!id.matches("[A-Za-z0-9_-]{1,128}")||key==null||key.getModulus().bitLength()!=3072)
            throw new IllegalArgumentException("Gönderen kimliği veya RSA 3072 anahtarı geçersiz.");
    }
    /** Özel anahtar nesnesini metin gösterimine dahil etmez. */
    @Override public String toString(){return "SigningKey[id="+id+"]";}
}
