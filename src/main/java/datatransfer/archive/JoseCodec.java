package datatransfer.archive;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import java.security.GeneralSecurityException;
import java.text.ParseException;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.*;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * Oracle Data Transfer parçalarını kapalı JWE ve JWS algoritma sözleşmesiyle korur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class JoseCodec {
    private static final int MANIFEST_BYTES=8*1024*1024;
    private static final int SIGNED_MANIFEST_BYTES=12*1024*1024;
    private static final int CHUNK_BYTES=4*1024*1024;
    private static final Set<String> JWE_FIELDS=Set.of("alg","enc","typ","kid","v","pid","seq","kind","compression");
    private static final Set<String> JWS_FIELDS=Set.of("alg","typ","kid","v","pid");
    private final JsonMapper json=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(3).maxStringLength(256).maxNumberLength(8).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    /** Veriyi sıkıştırıp RSA-OAEP-256 ve A256GCM ile yeni anahtar ve IV kullanarak şifreler. */
    public String encrypt(byte[] plain,CryptoContext context,RecipientKey recipient,int maxPlainBytes)throws IOException {
        try {
            limit(context,maxPlainBytes);if(plain==null||plain.length>maxPlainBytes||recipient==null)throw invalid();
            var header=new JWEHeader.Builder(JWEAlgorithm.RSA_OAEP_256,EncryptionMethod.A256GCM).type(new JOSEObjectType("ODTP"))
                .keyID(recipient.id()).customParam("v",1).customParam("pid",context.packageId().toString()).customParam("seq",context.sequence())
                .customParam("kind",context.kind()).customParam("compression","DEF").build();
            var object=new JWEObject(header,new Payload(compress(plain)));
            object.encrypt(new RSAEncrypter(recipient.key()));return object.serialize();
        } catch(JOSEException|IllegalArgumentException error){throw invalid();}
    }
    /** Önce GCM doğrular, sonra sınırlı açma uygular. Parça bağlamı ve yerel alıcı eşleşmelidir. */
    public byte[] decrypt(String compact,CryptoContext context,KeyProvider keys,int maxPlainBytes)throws IOException {
        try {
            limit(context,maxPlainBytes);int ceiling="MANIFEST".equals(context.kind())?SIGNED_MANIFEST_BYTES:CHUNK_BYTES;
            String[] parts=parts(compact,5,(ceiling+65536)*4/3+8192);
            var header=header(parts[0],JWE_FIELDS);
            text(header,"alg","RSA-OAEP-256");text(header,"enc","A256GCM");text(header,"typ","ODTP");text(header,"compression","DEF");
            text(header,"pid",context.packageId().toString());text(header,"kind",context.kind());integer(header,"v",1);integer(header,"seq",context.sequence());
            if(decoded(parts[1]).length!=384||decoded(parts[2]).length!=12||decoded(parts[4]).length!=16)throw invalid();
            decoded(parts[3]);
            var key=keys.recipientPrivate(keyId(header));if(key==null||key.getModulus().bitLength()!=3072)throw invalid();
            var object=JWEObject.parse(compact);object.decrypt(new RSADecrypter(key));
            return decompress(object.getPayload().toBytes(),maxPlainBytes);
        } catch(JOSEException|ParseException|GeneralSecurityException|IllegalArgumentException error){throw invalid();}
    }
    /** Manifestin tam baytlarını paket kimliğine bağlı PS256 imzasıyla korur. */
    public String sign(byte[] manifest,UUID packageId,SigningKey signer)throws IOException {
        try {
            if(manifest==null||manifest.length>MANIFEST_BYTES||packageId==null||signer==null)throw invalid();
            var header=new JWSHeader.Builder(JWSAlgorithm.PS256).type(new JOSEObjectType("ODTP-MANIFEST")).keyID(signer.id())
                .customParam("v",1).customParam("pid",packageId.toString()).build();
            var object=new JWSObject(header,new Payload(manifest));object.sign(new RSASSASigner(signer.key()));return object.serialize();
        } catch(JOSEException|IllegalArgumentException error){throw invalid();}
    }
    /** Yalnız yerel güvenilir gönderenle doğrulanan manifestin tam baytlarını döndürür. */
    public byte[] verify(String compact,UUID packageId,KeyProvider keys)throws IOException {
        try {
            if(packageId==null)throw invalid();String[] parts=parts(compact,3,SIGNED_MANIFEST_BYTES);
            var header=header(parts[0],JWS_FIELDS);text(header,"alg","PS256");text(header,"typ","ODTP-MANIFEST");
            text(header,"pid",packageId.toString());integer(header,"v",1);
            byte[] payload=decoded(parts[1]);if(payload.length>MANIFEST_BYTES||decoded(parts[2]).length!=384)throw invalid();
            var key=keys.trustedSigner(keyId(header));if(key==null||key.getModulus().bitLength()!=3072)throw invalid();
            var object=JWSObject.parse(compact);if(!object.verify(new RSASSAVerifier(key)))throw invalid();return payload;
        } catch(JOSEException|ParseException|GeneralSecurityException|IllegalArgumentException error){throw invalid();}
    }
    private String[] parts(String compact,int count,int maximum)throws IOException {
        if(compact==null||compact.length()>maximum)throw invalid();String[] parts=compact.split("\\.",-1);if(parts.length!=count)throw invalid();
        for(String part:parts)if(!part.matches("[A-Za-z0-9_-]*"))throw invalid();return parts;
    }
    private byte[] decoded(String part)throws IOException {
        byte[] bytes=Base64.getUrlDecoder().decode(part);
        if(!Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(part))throw invalid();return bytes;
    }
    private JsonNode header(String part,Set<String> expected)throws IOException {
        if(part.length()>4096)throw invalid();byte[] bytes=decoded(part);
        try {
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            var header=json.readTree(text);if(header==null||!header.isObject())throw invalid();
            var fields=new HashSet<String>();header.fieldNames().forEachRemaining(fields::add);if(!fields.equals(expected))throw invalid();return header;
        } catch(IOException error){throw invalid();}
    }
    private void text(JsonNode header,String field,String expected)throws IOException {
        var node=header.get(field);if(node==null||!node.isTextual()||!node.textValue().equals(expected))throw invalid();
    }
    private void integer(JsonNode header,String field,int expected)throws IOException {
        var node=header.get(field);if(node==null||!node.isIntegralNumber()||!node.canConvertToInt()||node.intValue()!=expected)throw invalid();
    }
    private String keyId(JsonNode header)throws IOException {
        var node=header.get("kid");if(!node.isTextual()||!node.textValue().matches("[A-Za-z0-9_-]{1,128}"))throw invalid();return node.textValue();
    }
    private void limit(CryptoContext context,int maximum)throws IOException {
        if(context==null||maximum<1||maximum>("MANIFEST".equals(context.kind())?SIGNED_MANIFEST_BYTES:CHUNK_BYTES))throw invalid();
    }
    // JWE zip alanı kullanılmaz. Açma işlemi kütüphane içinde sınırsız çalışmadan önce GCM doğrulaması tamamlanır.
    private byte[] compress(byte[] plain)throws IOException {
        var compressor=new Deflater(Deflater.DEFAULT_COMPRESSION,true);
        try {
            var output=new ByteArrayOutputStream();byte[] buffer=new byte[8192];compressor.setInput(plain);compressor.finish();
            while(!compressor.finished()){int count=compressor.deflate(buffer);if(count==0)throw invalid();output.write(buffer,0,count);}return output.toByteArray();
        } finally{compressor.end();}
    }
    private byte[] decompress(byte[] compressed,int maximum)throws IOException {
        var inflater=new Inflater(true);
        try {
            var output=new ByteArrayOutputStream(Math.min(8192,maximum));byte[] buffer=new byte[8192];inflater.setInput(compressed);
            while(!inflater.finished()) {
                int count=inflater.inflate(buffer);if(count>maximum-output.size())throw invalid();output.write(buffer,0,count);
                if(count==0&&!inflater.finished())throw invalid();
            }
            if(inflater.getRemaining()!=0)throw invalid();return output.toByteArray();
        } catch(DataFormatException error){throw invalid();}finally{inflater.end();}
    }
    private IOException invalid(){return new IOException("Paket şifreleme veya doğrulama başarısız.");}
}
