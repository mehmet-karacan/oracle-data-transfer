package datatransfer.recovery;

import datatransfer.archive.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.*;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.security.GeneralSecurityException;
import java.text.ParseException;
import java.util.*;

/**
 * Oracle Data Transfer işlem günlüğü çerçevesini PS256 imzası ve RSA-OAEP-256 ile A256GCM şifrelemesiyle korur.
 * Paket protokolünden ayrı kapalı başlıklar kullanır. Sıkıştırma veya dış anahtar adresi kabul etmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class JournalCrypto {
    static final int MAX_PLAIN_BYTES=4*1024*1024;
    static final int MAX_COMPACT_BYTES=8*1024*1024;
    private static final Set<String> SIGNED_FIELDS=Set.of("alg","typ","kid","v","rid","seq","prev");
    private static final Set<String> ENCRYPTED_FIELDS=Set.of("alg","enc","typ","kid","v","rid","seq","prev");
    private final JsonMapper json=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(3).maxStringLength(256).maxNumberLength(12).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    /** Önce tam olay baytlarını imzalar, sonra her çağrıda yeni AES anahtarı ve IV ile şifreler. */
    String seal(byte[] plain,JournalContext context,RecipientKey recipient,SigningKey signer)throws IOException {
        try {
            if(plain==null||plain.length>MAX_PLAIN_BYTES||context==null||recipient==null||signer==null||recipient.key().getModulus().equals(signer.key().getModulus()))throw invalid();
            var signedHeader=new JWSHeader.Builder(JWSAlgorithm.PS256).type(new JOSEObjectType("ODTJ-EVENT")).keyID(signer.id()).customParam("v",1)
                .customParam("rid",context.runId().toString()).customParam("seq",context.sequence()).customParam("prev",context.previousHash()).build();
            var signed=new JWSObject(signedHeader,new Payload(plain));signed.sign(new RSASSASigner(signer.key()));
            var encryptedHeader=new JWEHeader.Builder(JWEAlgorithm.RSA_OAEP_256,EncryptionMethod.A256GCM).type(new JOSEObjectType("ODTJ")).keyID(recipient.id()).customParam("v",1)
                .customParam("rid",context.runId().toString()).customParam("seq",context.sequence()).customParam("prev",context.previousHash()).build();
            var encrypted=new JWEObject(encryptedHeader,new Payload(signed.serialize()));encrypted.encrypt(new RSAEncrypter(recipient.key()));
            String compact=encrypted.serialize();if(compact.length()>MAX_COMPACT_BYTES)throw invalid();return compact;
        } catch(JOSEException|IllegalArgumentException error){throw invalid();}
    }
    /** GCM, imza, yerel güvenilir anahtarlar ve iki başlıktaki çalışma bağlarını doğrular. */
    byte[] open(String compact,JournalContext context,KeyProvider keys)throws IOException {
        try {
            if(context==null||keys==null)throw invalid();var outerParts=parts(compact,5,MAX_COMPACT_BYTES);var outer=header(outerParts[0],ENCRYPTED_FIELDS,context,"ODTJ");
            text(outer,"alg","RSA-OAEP-256");text(outer,"enc","A256GCM");
            if(decode(outerParts[1]).length!=384||decode(outerParts[2]).length!=12||decode(outerParts[4]).length!=16)throw invalid();decode(outerParts[3]);
            var recipient=keys.recipientPrivate(keyId(outer));if(recipient==null||recipient.getModulus().bitLength()!=3072)throw invalid();
            var encrypted=JWEObject.parse(compact);encrypted.decrypt(new RSADecrypter(recipient));
            String signedText=utf8(encrypted.getPayload().toBytes());var innerParts=parts(signedText,3,MAX_PLAIN_BYTES*4/3+8192);var inner=header(innerParts[0],SIGNED_FIELDS,context,"ODTJ-EVENT");text(inner,"alg","PS256");
            byte[] plain=decode(innerParts[1]);if(plain.length>MAX_PLAIN_BYTES||decode(innerParts[2]).length!=384)throw invalid();
            var signer=keys.trustedSigner(keyId(inner));if(signer==null||signer.getModulus().bitLength()!=3072||signer.getModulus().equals(recipient.getModulus()))throw invalid();
            var signed=JWSObject.parse(signedText);if(!signed.verify(new RSASSAVerifier(signer)))throw invalid();return plain;
        } catch(IOException|JOSEException|GeneralSecurityException|ParseException|IllegalArgumentException error){throw invalid();}
    }
    private JsonNode header(String encoded,Set<String> expected,JournalContext context,String type)throws IOException {
        if(encoded.length()>4096)throw invalid();var node=json.readTree(utf8(decode(encoded)));if(node==null||!node.isObject())throw invalid();
        var fields=new HashSet<String>();node.fieldNames().forEachRemaining(fields::add);if(!fields.equals(expected))throw invalid();
        text(node,"typ",type);text(node,"rid",context.runId().toString());text(node,"prev",context.previousHash());number(node,"v",1);number(node,"seq",context.sequence());keyId(node);return node;
    }
    private void text(JsonNode node,String field,String expected)throws IOException {var value=node.get(field);if(value==null||!value.isTextual()||!value.textValue().equals(expected))throw invalid();}
    private void number(JsonNode node,String field,long expected)throws IOException {var value=node.get(field);if(value==null||!value.isIntegralNumber()||!value.canConvertToLong()||value.longValue()!=expected)throw invalid();}
    private String keyId(JsonNode node)throws IOException {var id=node.get("kid");if(id==null||!id.isTextual()||!id.textValue().matches("[A-Za-z0-9_-]{1,128}"))throw invalid();return id.textValue();}
    private String[] parts(String compact,int count,int maximum)throws IOException {
        if(compact==null||compact.length()>maximum)throw invalid();var parts=compact.split("\\.",-1);if(parts.length!=count)throw invalid();
        for(String part:parts)if(!part.matches("[A-Za-z0-9_-]*"))throw invalid();return parts;
    }
    private byte[] decode(String value)throws IOException {byte[] bytes=Base64.getUrlDecoder().decode(value);if(!Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(value))throw invalid();return bytes;}
    private String utf8(byte[] value)throws IOException {return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(value)).toString();}
    private IOException invalid(){return new IOException("İşlem günlüğü çerçevesi şifrelenemedi veya doğrulanamadı.");}
}
