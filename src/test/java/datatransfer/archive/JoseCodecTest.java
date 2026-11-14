package datatransfer.archive;

import org.junit.jupiter.api.*;
import java.io.IOException;
import java.security.*;
import java.security.interfaces.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import java.security.spec.MGF1ParameterSpec;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Gerçek JCA RSA anahtarlarıyla paket şifreleme, imza, bağlam ve açma sınırı ihlallerini sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JoseCodecTest {
    private KeyPair recipient,signer,other;
    private final JoseCodec codec=new JoseCodec();
    private final CryptoContext context=new CryptoContext(UUID.randomUUID(),0,"ROWS");
    private final byte[] plain="secret-marker Çağrı 😀\n".getBytes(StandardCharsets.UTF_8);
    @BeforeAll void generateKeys()throws Exception {
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);
        recipient=generator.generateKeyPair();signer=generator.generateKeyPair();other=generator.generateKeyPair();
    }
    @Test void encryptsAndSignsExactBinaryPayloadWithSeparateRoles()throws Exception {
        String encrypted=codec.encrypt(plain,context,recipientKey(),4096);
        assertFalse(encrypted.contains("secret-marker"));assertArrayEquals(plain,codec.decrypt(encrypted,context,keys(recipient,signer),4096));
        String signed=codec.sign(plain,context.packageId(),signingKey());
        assertArrayEquals(plain,codec.verify(signed,context.packageId(),keys(recipient,signer)));
        var manifestContext=new CryptoContext(context.packageId(),-1,"MANIFEST");
        String manifest=codec.encrypt(signed.getBytes(StandardCharsets.US_ASCII),manifestContext,recipientKey(),4096);
        assertArrayEquals(plain,codec.verify(new String(codec.decrypt(manifest,manifestContext,keys(recipient,signer),4096),StandardCharsets.US_ASCII),context.packageId(),keys(recipient,signer)));
    }
    @Test void generatesDifferentAesKeysAndIvsForEveryChunk()throws Exception {
        var first=codec.encrypt(plain,context,recipientKey(),4096).split("\\.");
        var second=codec.encrypt(plain,context,recipientKey(),4096).split("\\.");
        assertFalse(Arrays.equals(unwrap(first[1]),unwrap(second[1])));assertNotEquals(first[2],second[2]);
        assertEquals(32,unwrap(first[1]).length);assertEquals(12,Base64.getUrlDecoder().decode(first[2]).length);assertEquals(16,Base64.getUrlDecoder().decode(first[4]).length);
    }
    @Test void rejectsWrongRecipientUnknownSignerAndTampering()throws Exception {
        String encrypted=codec.encrypt(plain,context,recipientKey(),4096);
        assertThrows(IOException.class,()->codec.decrypt(encrypted,context,keys(other,signer),4096));
        var parts=encrypted.split("\\.");parts[4]=flip(parts[4]);
        assertThrows(IOException.class,()->codec.decrypt(String.join(".",parts),context,keys(recipient,signer),4096));
        String signed=codec.sign(plain,context.packageId(),signingKey());
        assertThrows(IOException.class,()->codec.verify(signed,context.packageId(),keys(recipient,other)));
        assertThrows(IOException.class,()->codec.verify(signed,context.packageId(),keys(recipient,null)));
        var signedParts=signed.split("\\.");signedParts[1]=flip(signedParts[1]);
        assertThrows(IOException.class,()->codec.verify(String.join(".",signedParts),context.packageId(),keys(recipient,signer)));
    }
    @Test void rejectsOtherPackageWrongOrderAndWrongContentKind()throws Exception {
        String encrypted=codec.encrypt(plain,context,recipientKey(),4096);
        for(var wrong:List.of(new CryptoContext(UUID.randomUUID(),0,"ROWS"),new CryptoContext(context.packageId(),1,"ROWS"),new CryptoContext(context.packageId(),0,"LOB")))
            assertThrows(IOException.class,()->codec.decrypt(encrypted,wrong,keys(recipient,signer),4096));
        String signed=codec.sign(plain,context.packageId(),signingKey());
        assertThrows(IOException.class,()->codec.verify(signed,UUID.randomUUID(),keys(recipient,signer)));
    }
    @Test void rejectsAlgorithmSubstitutionDuplicateHeadersAndEmbeddedKeys()throws Exception {
        String encrypted=codec.encrypt(plain,context,recipientKey(),4096);
        var parts=encrypted.split("\\.");String header=new String(Base64.getUrlDecoder().decode(parts[0]),StandardCharsets.UTF_8);
        for(String wrong:List.of(header.replace("RSA-OAEP-256","RSA1_5"),header.replace("A256GCM","A128GCM"),header.replaceFirst("\\{","{\"alg\":\"RSA-OAEP-256\","),header.replaceFirst("\\{","{\"jku\":\"https://untrusted.invalid/key\","))) {
            parts[0]=Base64.getUrlEncoder().withoutPadding().encodeToString(wrong.getBytes(StandardCharsets.UTF_8));
            assertThrows(IOException.class,()->codec.decrypt(String.join(".",parts),context,keys(recipient,signer),4096));
        }
    }
    @Test void enforcesPlaintextAndDecompressionLimitsWithoutLeakingPayload()throws Exception {
        byte[] large=new byte[1024*1024];Arrays.fill(large,(byte)'x');
        String encrypted=codec.encrypt(large,context,recipientKey(),large.length);
        var error=assertThrows(IOException.class,()->codec.decrypt(encrypted,context,keys(recipient,signer),1024));
        assertFalse(error.toString().contains("secret-marker"));assertNull(error.getCause());
        assertThrows(IOException.class,()->codec.encrypt(plain,context,recipientKey(),1));
    }
    @Test void rejectsCryptographicallyValidButForbiddenAlgorithms()throws Exception {
        var valid=JWEObject.parse(codec.encrypt(plain,context,recipientKey(),4096));
        valid.decrypt(new RSADecrypter(recipient.getPrivate()));var original=valid.getHeader();
        var weakHeader=new JWEHeader.Builder(JWEAlgorithm.RSA_OAEP_256,EncryptionMethod.A128GCM).type(original.getType()).keyID(original.getKeyID()).customParams(original.getCustomParams()).build();
        var weak=new JWEObject(weakHeader,valid.getPayload());weak.encrypt(new RSAEncrypter((RSAPublicKey)recipient.getPublic()));
        assertThrows(IOException.class,()->codec.decrypt(weak.serialize(),context,keys(recipient,signer),4096));
        var signed=JWSObject.parse(codec.sign(plain,context.packageId(),signingKey()));var signedHeader=signed.getHeader();
        var forbidden=new JWSObject(new JWSHeader.Builder(JWSAlgorithm.RS256).type(signedHeader.getType()).keyID(signedHeader.getKeyID()).customParams(signedHeader.getCustomParams()).build(),new Payload(plain));
        forbidden.sign(new RSASSASigner(signer.getPrivate()));
        assertThrows(IOException.class,()->codec.verify(forbidden.serialize(),context.packageId(),keys(recipient,signer)));
    }
    @Test void rejectsAuthenticatedTrailingAndTruncatedDeflateStreams()throws Exception {
        var valid=JWEObject.parse(codec.encrypt(plain,context,recipientKey(),4096));valid.decrypt(new RSADecrypter(recipient.getPrivate()));
        byte[] compressed=valid.getPayload().toBytes();
        for(byte[] broken:List.of(Arrays.copyOf(compressed,compressed.length+1),Arrays.copyOf(compressed,compressed.length-1))) {
            var forged=new JWEObject(valid.getHeader(),new Payload(broken));forged.encrypt(new RSAEncrypter((RSAPublicKey)recipient.getPublic()));
            assertThrows(IOException.class,()->codec.decrypt(forged.serialize(),context,keys(recipient,signer),4096));
        }
        assertArrayEquals(new byte[0],codec.decrypt(codec.encrypt(new byte[0],context,recipientKey(),4096),context,keys(recipient,signer),4096));
    }
    @Test void roundTripsMaximumIncompressibleChunkWithinContainerCipherLimit()throws Exception {
        byte[] maximum=new byte[4*1024*1024];new Random(31).nextBytes(maximum);
        String encrypted=codec.encrypt(maximum,context,recipientKey(),maximum.length);
        assertTrue(encrypted.length()<=6*1024*1024);assertArrayEquals(maximum,codec.decrypt(encrypted,context,keys(recipient,signer),maximum.length));
        assertThrows(IOException.class,()->codec.encrypt(new byte[maximum.length+1],context,recipientKey(),maximum.length));
    }
    @Test void rejectsWeakKeysAndInvalidContextBeforeCryptography()throws Exception {
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(2048);var weak=generator.generateKeyPair();
        assertThrows(IllegalArgumentException.class,()->new RecipientKey("weak",(RSAPublicKey)weak.getPublic()));
        assertThrows(IllegalArgumentException.class,()->new SigningKey("weak",(RSAPrivateKey)weak.getPrivate()));
        assertThrows(IllegalArgumentException.class,()->new RecipientKey("bad/key",(RSAPublicKey)recipient.getPublic()));
        assertThrows(IllegalArgumentException.class,()->new CryptoContext(context.packageId(),0,"MANIFEST"));
        assertThrows(IllegalArgumentException.class,()->new CryptoContext(context.packageId(),-1,"ROWS"));
    }
    private RecipientKey recipientKey(){return new RecipientKey("recipient",(RSAPublicKey)recipient.getPublic());}
    private SigningKey signingKey(){return new SigningKey("sender",(RSAPrivateKey)signer.getPrivate());}
    private String flip(String value){return (value.charAt(0)=='A'?"B":"A")+value.substring(1);}
    private byte[] unwrap(String encoded)throws Exception {
        var cipher=Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        cipher.init(Cipher.DECRYPT_MODE,recipient.getPrivate(),new OAEPParameterSpec("SHA-256","MGF1",MGF1ParameterSpec.SHA256,PSource.PSpecified.DEFAULT));
        return cipher.doFinal(Base64.getUrlDecoder().decode(encoded));
    }
    private KeyProvider keys(KeyPair receiver,KeyPair sender) {
        return new KeyProvider(){
            public RecipientKey recipient(String id)throws GeneralSecurityException{if(!"recipient".equals(id))throw new GeneralSecurityException();return recipientKey();}
            public SigningKey signing(String id)throws GeneralSecurityException{if(!"sender".equals(id))throw new GeneralSecurityException();return signingKey();}
            public RSAPrivateKey recipientPrivate(String id)throws GeneralSecurityException{if(!"recipient".equals(id))throw new GeneralSecurityException();return (RSAPrivateKey)receiver.getPrivate();}
            public RSAPublicKey trustedSigner(String id)throws GeneralSecurityException{if(!"sender".equals(id)||sender==null)throw new GeneralSecurityException();return (RSAPublicKey)sender.getPublic();}
        };
    }
}
