package datatransfer.profile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer profil dosyasının sıkı JSON sözleşmesini ve güvenli hata çıktısını sınar.
 * Dosya girdileri yapaydır ve ağ erişimi kullanılmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class ProfileLoaderTest {
    @Test void acceptsTypedMaskConstantAndRejectsUnsafeMaskPolicies() throws Exception {
        var node=(ObjectNode)new ObjectMapper().readTree(sample());
        var column=(ObjectNode)node.at("/tables/0/columns/2");column.put("masked",true);
        column.putObject("maskValue").put("type","VARCHAR2").put("value","hidden");
        assertDoesNotThrow(()->loader.parse(node.toString()));
        column.put("masked",false);assertThrows(ProfileFormatException.class,()->loader.parse(node.toString()));
        column.put("masked",true);column.putObject("maskValue").put("type","NUMBER").put("value","1");
        assertThrows(ProfileFormatException.class,()->loader.parse(node.toString()));
        column.remove("maskValue");column.put("nullable",false);assertThrows(ProfileFormatException.class,()->loader.parse(node.toString()));
    }
    private final ProfileLoader loader = new ProfileLoader();
    private String sample() throws Exception {
        return Files.readString(Path.of("examples/order-subset.profile.json"));
    }
    @Test void readsExampleProfile() throws Exception {
        var profile = loader.parse(sample());
        assertEquals("selected-orders", profile.name());
        assertEquals(2, profile.tables().size());
    }
    @Test void retainsExactQuotedNamesAndRejectsInvalidIdentifierBytes() throws Exception {
        String renamed = sample().replace("DESCRIPTION", "Ürün Açıklaması");
        assertDoesNotThrow(() -> loader.parse(renamed));
        for (String invalid : new String[]{"X\"Y", "X\nY", "ü".repeat(65), "X\u0000Y"}) {
            var node = (ObjectNode) new ObjectMapper().readTree(sample());
            ((ObjectNode)node.at("/tables/0/columns/2")).put("name",invalid);
            assertThrows(ProfileFormatException.class,() -> loader.parse(node.toString()));
        }
    }
    @Test void appliesDefaultLimitsWhenOmitted() throws Exception {
        var node = (ObjectNode) new ObjectMapper().readTree(sample()); node.remove("limits");
        var profile = loader.parse(node.toString());
        assertEquals(100000, profile.limits().maxRows());
        assertEquals(1073741824L, profile.limits().maxUncompressedBytes());
    }
    @Test void updateGenerationIsOptionalButStrictlyBoolean() throws Exception {
        assertFalse(loader.parse(sample()).tables().getFirst().columns().get(2).targetGeneratedOnUpdate());
        for(String value:new String[]{"null","\"true\"","1","{}"}) {
            var node=(ObjectNode)new ObjectMapper().readTree(sample());
            ((ObjectNode)node.at("/tables/0/columns/2")).set("targetGeneratedOnUpdate",new ObjectMapper().readTree(value));
            assertThrows(ProfileFormatException.class,()->loader.parse(node.toString()));
        }
    }
    @Test void rejectsRawSql() throws Exception {
        var node = (ObjectNode) new ObjectMapper().readTree(sample()); node.put("sql", "SELECT * FROM USERS");
        assertThrows(ProfileFormatException.class, () -> loader.parse(node.toString()));
    }
    @Test void rejectsDuplicateJsonFields() throws Exception {
        String input = sample().replace("\"profileVersion\": 1", "\"profileVersion\": 1, \"profileVersion\": 2");
        assertThrows(ProfileFormatException.class, () -> loader.parse(input));
    }
    @Test void rejectsTrailingJsonDocument() throws Exception {
        String input = sample() + "{}";
        assertThrows(ProfileFormatException.class, () -> loader.parse(input));
    }
    @Test void rejectsNullArraysAndUnknownNestedFields() throws Exception {
        var nullNode = (ObjectNode) new ObjectMapper().readTree(sample()); nullNode.putNull("roots");
        assertThrows(ProfileFormatException.class, () -> loader.parse(nullNode.toString()));
        var node = (ObjectNode) new ObjectMapper().readTree(sample());
        ((ObjectNode) node.at("/tables/0")).put("password", "sensitive-test-marker");
        var finalNode = node;
        var exception = assertThrows(ProfileFormatException.class, () -> loader.parse(finalNode.toString()));
        assertFalse(exception.getMessage().contains("sensitive-test-marker"));
    }
    @Test void rejectsInvalidSemanticProfile() throws Exception {
        var node = (ObjectNode) new ObjectMapper().readTree(sample());
        ((ObjectNode) node.at("/tables/0/columns/0")).put("masked", true);
        assertThrows(ProfileFormatException.class, () -> loader.parse(node.toString()));
    }
    @Test void rejectsOversizedInput() {
        assertThrows(ProfileFormatException.class, () -> loader.parse(" ".repeat(1048577)));
    }
    @Test void rejectsMalformedUtf8InsteadOfChangingFilterValue(@org.junit.jupiter.api.io.TempDir Path directory) throws Exception {
        var node = (ObjectNode) new ObjectMapper().readTree(sample());
        var filter = (ObjectNode) node.at("/roots/0/filters/0");
        filter.put("column", "DESCRIPTION"); filter.put("operator", "EQ");
        filter.putArray("values").addObject().put("type", "VARCHAR2").put("value", "~");
        byte[] bytes = node.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) if (bytes[i] == '~') bytes[i] = (byte) 0xff;
        Path file = directory.resolve("invalid.json"); Files.write(file, bytes);
        assertThrows(ProfileFormatException.class, () -> loader.read(file));
    }
    @Test void rejectsEmptyRawFilter() throws Exception {
        var node = (ObjectNode) new ObjectMapper().readTree(sample());
        ((ObjectNode) node.at("/tables/0/columns/2")).put("type", "RAW");
        var filter = (ObjectNode) node.at("/roots/0/filters/0");
        filter.put("column", "DESCRIPTION"); filter.put("operator", "EQ");
        filter.putArray("values").addObject().put("type", "RAW").put("value", "");
        assertThrows(ProfileFormatException.class, () -> loader.parse(node.toString()));
        filter.put("operator", "IN");
        assertThrows(ProfileFormatException.class, () -> loader.parse(node.toString()));
    }
}
