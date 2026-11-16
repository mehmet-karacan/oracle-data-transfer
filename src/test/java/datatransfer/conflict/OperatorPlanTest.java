package datatransfer.conflict;

import datatransfer.cli.OperatorChoices;
import datatransfer.codec.EncodedValue;
import datatransfer.decision.*;
import datatransfer.model.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer kayıt numaralı kararlarının doğru hedefe ve özgün önizlemeye bağlanmasını sınar.
 * Yapay önizleme kullanır. İş kuralı onayı ve veritabanı yazımı bu akış kodlayıcısının görevi değildir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OperatorPlanTest {
    @Test void mapsExplicitRowAndDeduplicatedCandidateNumbersWithoutInferringChoices()throws Exception {
        var preview=preview();var decisions=new OperatorChoices().read(input(choices(preview)),preview);
        assertEquals(2,decisions.rows().size());assertEquals(7,decisions.revision());
        assertEquals("1",decisions.rows().getFirst().source().key().values().getFirst().value());
        assertEquals("91",decisions.rows().getFirst().target().key().values().getFirst().value());
        assertEquals(Set.of("NOTE"),decisions.rows().getFirst().updateColumns());assertEquals(Set.of("NOTE"),decisions.rows().getFirst().nullOverwriteColumns());
        assertEquals(DecisionAction.SKIP_EXCLUDE,decisions.rows().getLast().action());assertNull(decisions.rows().getLast().target());
        assertTrue(new DecisionBindings().check(preview,decisions).valid());
    }
    @Test void rejectsIncompleteDuplicateForeignPreviewAndOutOfRangeChoices()throws Exception {
        var preview=preview();String valid=choices(preview);String[] lines=valid.split("\n");
        for(String altered:List.of(lines[0]+"\n"+lines[1]+"\n",valid+lines[1]+"\n",valid.replace("\"rowNumber\":1","\"rowNumber\":2"),
                valid.replace("\"rowNumber\":2","\"rowNumber\":3"),valid.replace(new PreviewHashes().preview(preview),"0".repeat(64)),
                valid.replace("\"candidateNumber\":2","\"candidateNumber\":3"),valid.replace("\"candidateNumber\":2","\"candidateNumber\":null")))
            assertThrows(IOException.class,()->new OperatorChoices().read(input(altered),preview));
    }
    @Test void rejectsImplicitDefaultsUnknownFieldsCoercionAndWrongActionColumns()throws Exception {
        var preview=preview();String valid=choices(preview);
        for(String altered:List.of(valid.replace("\"rowNumber\":1","\"rowNumber\":\"1\""),valid.replace("\"rowNumber\":1","\"rowNumber\":1.5"),
                valid.replace("\"revision\":7","\"revision\":0"),valid.replace("\"revision\":7","\"revision\":7,\"revision\":8"),
                valid.replace("\"UPDATE\"","\"UNKNOWN\""),valid.replace("\"UPDATE\"","\"INSERT_NEW\""),valid.replace("\"updateColumns\":[\"NOTE\"]","\"updateColumns\":[]"),
                valid.replace("\"updateColumns\":[\"NOTE\"]","\"updateColumns\":[\"NOTE\",\"NOTE\"]"),valid.replace("\"nullOverwriteColumns\":[\"NOTE\"]","\"nullOverwriteColumns\":[\"ID\"]"),
                valid.replace("\"candidateNumber\":null,",""),valid.replace("\"formatVersion\":1","\"secret\":\"private-value\",\"formatVersion\":1"))) {
            var failure=assertThrows(IOException.class,()->new OperatorChoices().read(input(altered),preview));assertFalse(failure.toString().contains("private-value"));assertNull(failure.getCause());
        }
    }
    @Test void preservesBothStreamsInBoundedPlanDocumentAndChecksBindings()throws Exception {
        var preview=preview();var decisions=new OperatorChoices().read(input(choices(preview)),preview);var codec=new PlanDocumentCodec();var bytes=new ByteArrayOutputStream();
        codec.write(preview,decisions,bytes,1024*1024);byte[] encoded=bytes.toByteArray();var restored=codec.read(new ByteArrayInputStream(encoded),encoded.length);
        assertEquals(12345,restored.preview().targetScn());assertEquals(new PreviewHashes().preview(preview),new PreviewHashes().preview(restored.preview()));assertEquals(decisions,restored.decisions());
        assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(encoded),encoded.length-1));
        assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(Arrays.copyOf(encoded,encoded.length-1)),1024*1024));
        assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(Arrays.copyOf(encoded,encoded.length+1)),1024*1024));
        byte[] badLength=encoded.clone();java.nio.ByteBuffer.wrap(badLength,8,8).putLong(Long.MAX_VALUE);
        assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(badLength),1024*1024));
        var other=new DecisionSet(1,7,decisions.packageHash(),decisions.profileHash(),"0".repeat(64),decisions.target(),decisions.rows());
        assertThrows(IOException.class,()->codec.write(preview,other,OutputStream.nullOutputStream(),1024*1024));
    }
    private String choices(Preview preview)throws Exception {return "{\"formatVersion\":1,\"previewHash\":\""+new PreviewHashes().preview(preview)+"\",\"revision\":7}\n"
        +"{\"rowNumber\":2,\"action\":\"SKIP_EXCLUDE\",\"candidateNumber\":null,\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n"
        +"{\"rowNumber\":1,\"action\":\"UPDATE\",\"candidateNumber\":2,\"updateColumns\":[\"NOTE\"],\"nullOverwriteColumns\":[\"NOTE\"]}\n";}
    private InputStream input(String value){return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));}
    private Preview preview()throws Exception {
        var target=new TableId("OWNER","TARGET");var column=new ColumnMetadata("ID","NUMBER",null,22,10,0,0,null,false,1,false,false,false,null,null,false,null,null);
        var table=new TableMetadata(target,false,Map.of("ID",column),List.of(),List.of(),List.of(),true,true,Set.of(),Set.of("SELECT"));
        var metadata=new MetadataSnapshot(new TargetIdentity("TGT","TGT",null,"SERVICE","USER","OWNER",19,"19","driver"),MetadataSide.TARGET,Map.of(target,table),Map.of(),List.of(),Instant.EPOCH);
        var source=new SourceRowId(new SourceDatabaseIdentity("SRC","SRC",null),new TableId("SOURCE","TABLE_A"),key("1"));
        var candidates=new ArrayList<MatchCandidate>();for(String value:List.of("90","90","91"))candidates.add(new MatchCandidate(new TargetRowId(target,key(value)),new MatchRule(MatchRule.Kind.PRIMARY_KEY,"OWNER","PK",List.of("ID")),Map.of("ID",new EncodedValue(OracleType.NUMBER,value,null))));
        var rows=new LinkedHashMap<SourceRowId,RowPreview>();rows.put(source,new RowPreview(new MatchResolution(source,MatchResolution.Status.AMBIGUOUS,MatchResolution.Reason.DIFFERENT_TARGETS,candidates),List.of()));
        var second=new SourceRowId(source.source(),source.table(),key("2"));rows.put(second,new RowPreview(new MatchResolution(second,MatchResolution.Status.NONE,MatchResolution.Reason.NO_MATCH,List.of()),List.of()));
        return new Preview("a".repeat(64),"b".repeat(64),new PreviewHashes().metadata(metadata),metadata,12345,rows,Set.of(),new ReferenceCatalog(true,Map.of(target,List.of())));
    }
    private KeyTuple key(String value){return new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,value)));}
}
