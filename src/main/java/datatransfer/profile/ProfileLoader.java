package datatransfer.profile;

import datatransfer.model.Profile;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.CharacterCodingException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * JSON aktarım profilini sürümlü sözleşmeye göre okuyup doğrulanmış modele dönüştürür.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ProfileLoader {
    private static final int MAX_PROFILE_BYTES = 1_048_576;
    private final JsonMapper mapper;
    private final JsonSchema schema;
    private final ProfileValidator validator = new ProfileValidator();

    /** Paket içindeki yerel JSON Schema ile sıkı profil okuyucusunu hazırlar. */
    public ProfileLoader() {
        var factory = JsonFactory.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(32).maxStringLength(65_536).maxNumberLength(256).build())
                .build();
        mapper = JsonMapper.builder(factory)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();
        try (var input = ProfileLoader.class.getResourceAsStream("/schema/profile-v1.json")) {
            if (input == null) throw new IllegalStateException("Profil şeması dağıtımda bulunamadı.");
            schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(input);
        } catch (IOException exception) {
            throw new IllegalStateException("Profil şeması okunamadı.");
        }
    }

    /** Boyutu sınırlı UTF-8 profil dosyasını okur. Veri tabanına bağlanmaz. */
    public Profile read(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(MAX_PROFILE_BYTES + 1);
            if (bytes.length > MAX_PROFILE_BYTES) throw new ProfileFormatException("Profil dosyası boyut sınırını aşıyor.");
            try {
                String json = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes)).toString();
                return parse(json);
            } catch (CharacterCodingException exception) {
                throw new ProfileFormatException("Profil dosyası geçerli UTF-8 olmalıdır.");
            }
        }
    }

    /** JSON yapısını ve seçim kurallarını doğrular. Hata mesajına alan değerlerini eklemez. */
    public Profile parse(String json) {
        if (json == null || json.length() > MAX_PROFILE_BYTES || json.getBytes(StandardCharsets.UTF_8).length > MAX_PROFILE_BYTES) {
            throw new ProfileFormatException("Profil dosyası boyut sınırını aşıyor veya boş.");
        }
        try {
            var tree = mapper.readTree(json);
            if (tree == null || !schema.validate(tree).isEmpty()) throw new ProfileFormatException("Profil JSON şemasıyla uyumlu değil.");
            var profile = mapper.treeToValue(tree, Profile.class);
            var result = validator.validate(profile);
            if (!result.valid()) {
                var issue = result.issues().getFirst();
                throw new ProfileFormatException(issue.code() + " " + issue.path() + ": " + issue.message());
            }
            return profile;
        } catch (ProfileFormatException exception) {
            throw exception;
        } catch (IOException | IllegalArgumentException exception) {
            throw new ProfileFormatException("Profil JSON içeriği veya tipli değeri geçersiz.");
        }
    }
}

