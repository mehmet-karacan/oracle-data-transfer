package datatransfer.archive;

import java.nio.file.*;
import java.io.*;
import java.security.*;
import java.security.interfaces.*;
import java.util.*;

/**
 * Oracle Data Transfer anahtarlarını parola korumalı PKCS12 deposundan rollerine göre yükler.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class Pkcs12KeyProvider implements KeyProvider,AutoCloseable {
    private static final int MAX_STORE_BYTES=16*1024*1024;
    private final Map<String,RecipientKey> recipients=new HashMap<>();
    private final Map<String,SigningKey> signers=new HashMap<>();
    private final Map<String,RSAPrivateKey> decryption=new HashMap<>();
    private final Map<String,RSAPublicKey> trusted=new HashMap<>();
    private boolean closed;
    /** Parolayı kopyalayarak kullanır. Çağıran kendi parola dizisinin temizliğinden sorumludur. */
    public Pkcs12KeyProvider(Path path,char[] password)throws IOException {
        if(path==null||password==null||password.length==0||password.length>4096)throw invalid();
        char[] copy=password.clone();byte[] encoded=null;
        try {
            try(var input=Files.newInputStream(path)){encoded=input.readNBytes(MAX_STORE_BYTES+1);}
            if(encoded.length>MAX_STORE_BYTES)throw invalid();
            var store=KeyStore.getInstance("PKCS12");store.load(new ByteArrayInputStream(encoded),copy);
            if(store.size()==0||store.size()>256)throw invalid();
            var aliases=store.aliases();while(aliases.hasMoreElements())load(store,aliases.nextElement(),copy);
        } catch(IOException|GeneralSecurityException|IllegalArgumentException error){close();throw invalid();}
        finally{Arrays.fill(copy,'\0');if(encoded!=null)Arrays.fill(encoded,(byte)0);}
    }
    /** Güvenilmiş alıcı kimliklerini verir. */
    public Set<String> recipientIds(){requireOpen();return Set.copyOf(recipients.keySet());}
    /** Yerel imzalayıcı kimliklerini verir. */
    public Set<String> signingIds(){requireOpen();return Set.copyOf(signers.keySet());}
    /** Güvenilmiş gönderen kimliklerini verir. */
    public Set<String> trustedSignerIds(){requireOpen();return Set.copyOf(trusted.keySet());}
    @Override public RecipientKey recipient(String id)throws GeneralSecurityException {return lookup(recipients,id);}
    @Override public SigningKey signing(String id)throws GeneralSecurityException {return lookup(signers,id);}
    @Override public RSAPrivateKey recipientPrivate(String id)throws GeneralSecurityException {return lookup(decryption,id);}
    @Override public RSAPublicKey trustedSigner(String id)throws GeneralSecurityException {return lookup(trusted,id);}
    /** Anahtar referanslarını bırakır ve yeniden kullanımı engeller. JVM bellek sıfırlama garantisi vermez. */
    @Override public void close() {closed=true;recipients.clear();signers.clear();decryption.clear();trusted.clear();}
    private void load(KeyStore store,String alias,char[] password)throws GeneralSecurityException,IOException {
        int dot=alias.indexOf('.');if(dot<1)throw invalid();String role=alias.substring(0,dot),id=alias.substring(dot+1);
        if(!Set.of("recipient","signing","trusted").contains(role)||!id.matches("[a-z0-9_-]{1,128}"))throw invalid();
        var certificate=store.getCertificate(alias);if(certificate==null||!(certificate.getPublicKey() instanceof RSAPublicKey publicKey))throw invalid();
        var recipient=new RecipientKey(id,publicKey);RSAPrivateKey privateKey=null;
        if(store.isKeyEntry(alias)) {
            var key=store.getKey(alias,password);
            if(!(key instanceof RSAPrivateKey rsa)||!rsa.getModulus().equals(publicKey.getModulus())
                ||(rsa instanceof RSAPrivateCrtKey crt&&!crt.getPublicExponent().equals(publicKey.getPublicExponent())))throw invalid();
            privateKey=rsa;
        }
        switch(role) {
            case "recipient" -> {recipients.put(id,recipient);if(privateKey!=null)decryption.put(id,privateKey);}
            case "signing" -> {if(privateKey==null)throw invalid();signers.put(id,new SigningKey(id,privateKey));}
            case "trusted" -> {if(privateKey!=null)throw invalid();trusted.put(id,publicKey);}
            default -> throw invalid();
        }
    }
    private <T>T lookup(Map<String,T> keys,String id)throws GeneralSecurityException {
        requireOpen();T key=keys.get(id);if(key==null)throw new GeneralSecurityException("İstenen rolde güvenilir yerel anahtar yok.");return key;
    }
    private void requireOpen(){if(closed)throw new IllegalStateException("Anahtar deposu kapalı.");}
    private IOException invalid(){return new IOException("PKCS12 anahtar deposu açılamadı veya rol kuralları geçersiz.");}
}
