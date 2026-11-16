package datatransfer.cli;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.cfg.*;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.annotation.*;
import datatransfer.model.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.Map;

/**
 * Oracle Data Transfer operatör ayarını kapalı alan sözleşmesi ve bir MiB giriş sınırıyla okur.
 * Göreli yolları ayar dosyasının klasörüne bağlar. JSON hatalarının ham içeriğini dışarı taşımaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OperatorConfigLoader {
    private static final int MAX_BYTES=1_048_576;
    private final JsonMapper mapper=JsonMapper.builder(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(12).maxStringLength(4096).maxNumberLength(16).build()).build())
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
            DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS,DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
            DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .withCoercionConfig(LogicalType.Textual,config->config.setCoercion(CoercionInputShape.Integer,CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Float,CoercionAction.Fail).setCoercion(CoercionInputShape.Boolean,CoercionAction.Fail)).build();

    /** UTF-8 ayarını doğrular. Sır çözmez, klasör oluşturmaz ve veritabanına bağlanmaz. */
    public OperatorConfig read(Path file)throws IOException {
        try {
            Path path=file.toAbsolutePath().normalize();byte[] bytes;
            try(var input=Files.newInputStream(path)){bytes=input.readNBytes(MAX_BYTES+1);}
            if(bytes.length>MAX_BYTES)throw invalid();
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            var value=mapper.readValue(text,Document.class);Path base=path.getParent();
            return new OperatorConfig(value.formatVersion(),resolve(base,value.workspace()),connection(base,value.source()),connection(base,value.target()),
                keys(base,value.packageKeys()),keys(base,value.operatorKeys()),value.secretEnvironment());
        }catch(IOException|RuntimeException failure){throw invalid();}
    }
    private ConnectionProfile connection(Path base,ConnectionDocument value) {
        TlsDocument tls=value.tls;
        return new ConnectionProfile(value.host,value.port,value.serviceName,value.username,value.credentialRef,value.transport,
            tls==null?null:new TlsProfile(resolve(base,tls.trustStore()),tls.trustStoreType(),tls.passwordRef()));
    }
    private OperatorConfig.KeyStoreSettings keys(Path base,KeyDocument value) {
        return new OperatorConfig.KeyStoreSettings(resolve(base,value.path()),value.passwordRef(),value.recipientId(),value.signingId());
    }
    private Path resolve(Path base,String value) {
        if(value==null||value.isBlank()||value.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException();
        return base.resolve(value).normalize().toAbsolutePath();
    }
    private IOException invalid(){return new IOException("Operatör ayarı okunamadı veya kapalı JSON sözleşmesiyle uyuşmuyor.");}

    /**
     * JSON ayarının yalnız izin verilen bağlantı ve dosya alanlarını okumak için kullanılır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Document(int formatVersion,String workspace,ConnectionDocument source,ConnectionDocument target,
        KeyDocument packageKeys,KeyDocument operatorKeys,Map<String,String> secretEnvironment){}

    /**
     * Anahtar deposunun çözülmemiş dosya yolunu ve parola içermeyen rol referanslarını okur.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record KeyDocument(String path,String passwordRef,String recipientId,String signingId){}

    /**
     * Eski altı bağlantı alanını zorunlu tutar. Eksik TLS alanı ile açık null TLS değerini ayırır.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    private static final class ConnectionDocument {
        private final String host,serviceName,username,credentialRef;private final int port;private final OracleTransport transport;private TlsDocument tls;
        @JsonCreator ConnectionDocument(@JsonProperty("host")String host,@JsonProperty("port")int port,@JsonProperty("serviceName")String serviceName,
            @JsonProperty("username")String username,@JsonProperty("credentialRef")String credentialRef,@JsonProperty("transport")OracleTransport transport) {
            this.host=host;this.port=port;this.serviceName=serviceName;this.username=username;this.credentialRef=credentialRef;this.transport=transport;
        }
        @JsonSetter(value="tls",nulls=Nulls.FAIL) public void setTls(TlsDocument value){tls=value;}
    }
    /**
     * TCPS güven dosyasının çözülmemiş yolunu ve yalnız parola referansını okur.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    private record TlsDocument(String trustStore,String trustStoreType,String passwordRef){}
}
