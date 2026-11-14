package datatransfer.profile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import datatransfer.model.Profile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer profillerinde yanlış kayıt seçimi ve anahtar kaybı doğuran kuralları sınar.
 * Testler yapay profil verisi kullanır ve veritabanına bağlanmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class ProfileValidatorTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ProfileValidator validator = new ProfileValidator();

    private ObjectNode sample() throws Exception {
        return (ObjectNode) mapper.readTree(Files.readString(Path.of("examples/order-subset.profile.json")));
    }

    private ValidationResult validate(ObjectNode node) throws Exception {
        return validator.validate(mapper.treeToValue(node, Profile.class));
    }

    private void rejects(ObjectNode node, String code) throws Exception {
        var result = validate(node);
        assertFalse(result.valid());
        assertTrue(result.issues().stream().anyMatch(issue -> issue.code().equals(code)), result.toString());
    }

    @Test void acceptsSelectedOrdersWithBoundValues() throws Exception {
        assertTrue(validate(sample()).valid());
    }
    @Test void rejectsUnknownProfileVersion() throws Exception {
        var node = sample(); node.put("profileVersion", 2);
        rejects(node, "UNSUPPORTED_VERSION");
    }
    @Test void rejectsMissingStableKey() throws Exception {
        var node = sample(); ((ObjectNode) node.at("/tables/0/key")).putArray("columns");
        rejects(node, "MISSING_STABLE_KEY");
    }
    @Test void rejectsNullableUniqueIdentity() throws Exception {
        var node = sample();
        ((ObjectNode) node.at("/tables/0/key")).put("kind", "UNIQUE");
        ((ObjectNode) node.at("/tables/0/columns/0")).put("nullable", true);
        rejects(node, "NULLABLE_KEY");
    }
    @ParameterizedTest @ValueSource(strings = {"masked", "included"})
    void rejectsMaskedOrExcludedKey(String field) throws Exception {
        var node = sample();
        ((ObjectNode) node.at("/tables/0/columns/0")).put(field, field.equals("masked"));
        rejects(node, "PROTECTED_COLUMN");
    }
    @Test void protectsForeignKeysEvenWhenTheyAreNotPrimaryKeys() throws Exception {
        var node = sample(); ((ObjectNode) node.at("/tables/0/columns/1")).put("masked", true);
        rejects(node, "PROTECTED_COLUMN");
    }
    @Test void rejectsNullableMatchKey() throws Exception {
        var node = sample(); ((ObjectNode) node.at("/tables/1/columns/1")).put("nullable", true);
        rejects(node, "NULLABLE_MATCH_KEY");
    }
    @Test void rejectsUnknownFilterColumn() throws Exception {
        var node = sample(); ((ObjectNode) node.at("/roots/0/filters/0")).put("column", "MISSING");
        rejects(node, "UNKNOWN_COLUMN");
    }
    @Test void rejectsEmptyInFilterRatherThanSelectingEverything() throws Exception {
        var node = sample(); ((ObjectNode) node.at("/roots/0/filters/0")).putArray("values");
        rejects(node, "FILTER_ARITY");
    }
    @Test void rejectsUnfilteredRoot() throws Exception {
        var node = sample(); ((ObjectNode) node.at("/roots/0")).putArray("filters");
        rejects(node, "UNFILTERED_ROOT");
    }
    @Test void rejectsUnknownRelationPath() throws Exception {
        var node = sample();
        ((ObjectNode) node.at("/roots/0")).putArray("relationPaths").addArray().add("missing");
        rejects(node, "UNKNOWN_RELATION");
    }
    @Test void rejectsDisconnectedRelationPath() throws Exception {
        var node = sample();
        ((ObjectNode) node.at("/roots/0/table")).put("name", "CUSTOMERS");
        ((ObjectNode) node.at("/roots/0/filters/0")).put("column", "ID");
        rejects(node, "DISCONNECTED_PATH");
    }
    @Test void rejectsUnequalCompositeRelationLengths() throws Exception {
        var node = sample(); ((ObjectNode) node.at("/relations/0")).putArray("toColumns").add("ID").add("CUSTOMER_NO");
        rejects(node, "RELATION_ARITY");
    }
    @Test void rejectsDuplicateTableDeclarations() throws Exception {
        var node = sample(); ((com.fasterxml.jackson.databind.node.ArrayNode) node.get("tables")).add(node.at("/tables/0").deepCopy());
        rejects(node, "DUPLICATE_TABLE");
    }
    @Test void enforcesDefaultLimits() throws Exception {
        var node = sample(); ((ObjectNode) node.get("limits")).put("maxRows", 100001);
        rejects(node, "LIMIT_OUT_OF_RANGE");
        node = sample(); ((ObjectNode) node.get("limits")).put("maxUncompressedBytes", 1073741825L);
        rejects(node, "LIMIT_OUT_OF_RANGE");
    }
    @Test void rejectsRowLimitLargerThanChunk() throws Exception {
        var node = sample(); ((ObjectNode) node.get("limits")).put("chunkBytes", 1024);
        rejects(node, "INCONSISTENT_LIMITS");
    }
    @Test void requiresSequenceNameForSequenceStrategy() throws Exception {
        var node = sample(); ((ObjectNode) node.at("/tables/0/idStrategy")).putNull("sequence");
        rejects(node, "MISSING_SEQUENCE");
    }
    @ParameterizedTest @ValueSource(strings={"masked","excluded","LOB"})
    void rejectsIncompatibleTargetGeneratedColumn(String variant)throws Exception {
        var node=sample();var column=(ObjectNode)node.at("/tables/0/columns/0");column.put("targetGenerated",true);
        switch(variant){case "masked"->column.put("masked",true);case "excluded"->column.put("included",false);case "LOB"->column.put("type","BLOB");}
        rejects(node,"INVALID_GENERATED_COLUMN");
    }
}
