package datatransfer.recovery;

import datatransfer.archive.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.*;
import org.junit.jupiter.api.*;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer işlem günlüğü çerçevelerinin imzasını, şifresini ve sıra bağını gerçek RSA anahtarlarıyla sınar.
 * Paket alanıyla günlük alanının birbirinin yerine kullanılamadığını kontrol eder.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JournalCryptoTest {
    private ArchiveTestKeys keys;
    private final JournalCrypto codec=new JournalCrypto();
    private final JournalContext context=new JournalContext(UUID.randomUUID(),0,"0".repeat(64));
    private final byte[] payload="{\"value\":\"private-test-value-İğ\"}".getBytes(StandardCharsets.UTF_8);
    @BeforeAll void keys()throws Exception {keys=new ArchiveTestKeys();}
    @Test void encryptsAndAuthenticatesFreshFrames()throws Exception {
        String first=seal(context),second=seal(context);assertNotEquals(first,second);assertNotEquals(first.split("\\.")[2],second.split("\\.")[2]);assertFalse(first.contains("private-test-value"));
        assertArrayEquals(payload,codec.open(first,context,keys));assertArrayEquals(payload,codec.open(second,context,keys));
    }
    @Test void refusesAnotherRunSequenceOrPreviousFrame()throws Exception {
        String frame=seal(context);
        for(var wrong:List.of(new JournalContext(UUID.randomUUID(),0,"0".repeat(64)),new JournalContext(context.runId(),1,"a".repeat(64)),new JournalContext(context.runId(),0,"b".repeat(64))))
            assertThrows(IOException.class,()->codec.open(frame,wrong,keys));
    }
    @Test void refusesWrongKeysAndChangedCiphertext()throws Exception {
        String frame=seal(context);var wrong=new ArchiveTestKeys();assertThrows(IOException.class,()->codec.open(frame,context,wrong));
        KeyProvider wrongSigner=new KeyProvider() {
            public RecipientKey recipient(String id)throws java.security.GeneralSecurityException{return keys.recipient(id);}
            public SigningKey signing(String id)throws java.security.GeneralSecurityException{return keys.signing(id);}
            public java.security.interfaces.RSAPrivateKey recipientPrivate(String id)throws java.security.GeneralSecurityException{return keys.recipientPrivate(id);}
            public java.security.interfaces.RSAPublicKey trustedSigner(String id)throws java.security.GeneralSecurityException{return wrong.trustedSigner(id);}
        };
        assertThrows(IOException.class,()->codec.open(frame,context,wrongSigner));
        var parts=frame.split("\\.",-1);int pos=parts[3].length()/2;parts[3]=parts[3].substring(0,pos)+(parts[3].charAt(pos)=='A'?'B':'A')+parts[3].substring(pos+1);
        var failure=assertThrows(IOException.class,()->codec.open(String.join(".",parts),context,keys));assertFalse(failure.toString().contains("private-test-value"));assertNull(failure.getCause());
    }
    @Test void refusesValidEncryptionWithAnUnrecognizedHeader()throws Exception {
        var original=JWEObject.parse(seal(context));original.decrypt(new RSADecrypter(keys.recipientPrivate("recipient")));
        var custom=new HashMap<String,Object>(original.getHeader().getCustomParams());custom.put("unexpected",true);
        var header=new JWEHeader.Builder(original.getHeader()).customParams(custom).build();
        var changed=new JWEObject(header,original.getPayload());changed.encrypt(new RSAEncrypter(keys.recipient("recipient").key()));
        assertThrows(IOException.class,()->codec.open(changed.serialize(),context,keys));
    }
    @Test void journalAndPackageFramesCannotBeInterchanged()throws Exception {
        var packageCodec=new JoseCodec();var packageContext=new CryptoContext(context.runId(),0,"ROWS");
        var frame=packageCodec.encrypt(payload,packageContext,keys.recipient("recipient"),1024);
        assertThrows(IOException.class,()->codec.open(frame,context,keys));
        String journal=seal(context);assertThrows(IOException.class,()->packageCodec.decrypt(journal,packageContext,keys,1024));
    }
    @Test void rejectsOversizedDataAndSameRoleKeys()throws Exception {
        assertThrows(IOException.class,()->codec.seal(new byte[4*1024*1024+1],context,keys.recipient("recipient"),keys.signing("sender")));
        var same=new RecipientKey("same",keys.trustedSigner("sender"));assertThrows(IOException.class,()->codec.seal(payload,context,same,keys.signing("sender")));
    }
    private String seal(JournalContext value)throws Exception{return codec.seal(payload,value,keys.recipient("recipient"),keys.signing("sender"));}
}
