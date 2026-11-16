package datatransfer.archive;

import datatransfer.model.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Yapay Oracle şemasıyla manifest toplamlarını, parça sırasını ve profil uyuşmazlıklarını sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class ManifestCodecTest {
    private final ManifestCodec codec=new ManifestCodec();
    private final JsonMapper json=new JsonMapper();
    static PackageManifest sample() {
        var id=new TableId("APP","ITEMS");
        var column=new ColumnMetadata("ID","NUMBER",null,22,null,null,0,null,false,1,false,false,false,null,null,false,null,null);
        var table=new TableMetadata(id,false,Map.of("ID",column),List.of(new ConstraintMetadata("APP","ITEM_PK","P",List.of("ID"),true,true,false,false,null,List.of(),null)),List.of(),List.of(),true,true,Set.of(),Set.of("SELECT"));
        var definition=new TableProfile(id,id,new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,true)),List.of(),new IdStrategy(IdStrategyType.PRESERVE,null));
        var profile=new Profile(1,"sample",List.of(definition),List.of(new RootSelection(id,List.of(new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"1")))),List.of())),List.of(),null);
        var source=new TargetIdentity("DB","DB","PDB","SERVICE","APP","APP",19,"19","test");
        return new PackageManifest(1,UUID.randomUUID(),profile,source,123,List.of(table),List.of(),List.of(new ChunkDescriptor(0,"ROWS","rows",0,512,"0".repeat(64))),List.of(new TableCount(id,1)),1,512);
    }
    @Test void roundTripsClosedManifestAndExactMetadata()throws Exception {
        var manifest=sample();assertEquals(manifest,codec.decode(codec.encode(manifest)));
        assertEquals("chunks/00000000.jwe",manifest.chunks().getFirst().entryName());
    }
    @Test void optionalGeneratedFlagDoesNotRelaxOtherRequiredManifestFields()throws Exception {
        ObjectNode original=json.valueToTree(sample());assertFalse(original.at("/profile/tables/0/columns/0").has("targetGenerated"));
        assertFalse(codec.decode(json.writeValueAsBytes(original)).profile().tables().getFirst().columns().getFirst().targetGenerated());
        for(String change:List.of("flag-null","flag-string","profile-required","metadata-required","check-required","check-malformed")) {
            var node=original.deepCopy();var column=(ObjectNode)node.at("/profile/tables/0/columns/0");
            switch(change) {
                case "flag-null"->column.putNull("targetGenerated");case "flag-string"->column.put("targetGenerated","false");
                case "profile-required"->column.remove("included");case "metadata-required"->((ObjectNode)node.at("/tables/0/columns/ID")).remove("ordinal");
                case "check-required"->((ObjectNode)node.at("/tables/0")).remove("checkConstraintsHash");
                case "check-malformed"->((ObjectNode)node.at("/tables/0")).put("checkConstraintsHash","not-a-hash");
            }
            assertThrows(IOException.class,()->codec.decode(json.writeValueAsBytes(node)),change);
        }
    }
    @Test void rejectsWrongTotalsOrderKindsAndMetadata()throws Exception {
        for(String change:List.of("rowCount","payloadBytes","sequence","part","kind","metadata","profile","scn","schema")) {
            ObjectNode node=json.valueToTree(sample());
            switch(change) {
                case "rowCount" -> node.put("rowCount",2);
                case "payloadBytes" -> node.put("payloadBytes",513);
                case "sequence" -> ((ObjectNode)node.at("/chunks/0")).put("sequence",1);
                case "part" -> ((ObjectNode)node.at("/chunks/0")).put("part",1);
                case "kind" -> ((ObjectNode)node.at("/chunks/0")).put("kind","SQL");
                case "metadata" -> ((ObjectNode)node.at("/tables/0/columns/ID")).put("nullable",true);
                case "profile" -> ((ObjectNode)node.get("profile")).put("profileVersion",9);
                case "scn" -> node.put("sourceScn",0);
                case "schema" -> node.putArray("tables");
            }
            assertThrows(IOException.class,()->codec.decode(json.writeValueAsBytes(node)),change);
        }
    }
    @Test void rejectsUnknownMissingDuplicateCoercedAndOversizedFields()throws Exception {
        String valid=json.writeValueAsString(sample());
        for(String invalid:List.of(valid.replace("\"formatVersion\":1","\"formatVersion\":1,\"extra\":\"secret-marker\""),
            valid.replace("\"formatVersion\":1","\"formatVersion\":1,\"formatVersion\":1"),valid.replace("\"rowCount\":1","\"rowCount\":null"),
            valid.replace("\"rowCount\":1","\"rowCount\":1.5"),valid.replace("\"sourceScn\":123,",""),valid.replace("\"rowCount\":1","\"rowCount\":\"1\""))) {
            var error=assertThrows(IOException.class,()->codec.decode(invalid.getBytes(StandardCharsets.UTF_8)));
            assertFalse(error.toString().contains("secret-marker"));assertNull(error.getCause());
        }
        assertThrows(IOException.class,()->codec.decode(new byte[8*1024*1024+1]));
        assertThrows(IOException.class,()->codec.decode(new byte[]{(byte)255}));
    }
    @Test void rejectsUnsafeSourceMetadataPrecisionAndLengthBeforeDecodingRows()throws Exception {
        for(String field:List.of("precision","scale","charLength","dataLength")) {
            ObjectNode node=json.valueToTree(sample());((ObjectNode)node.at("/tables/0/columns/ID")).put(field,Integer.MAX_VALUE);
            assertThrows(IOException.class,()->codec.decode(json.writeValueAsBytes(node)),field);
        }
    }
}
