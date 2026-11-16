package datatransfer.conflict;

import datatransfer.codec.EncodedValue;
import datatransfer.model.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer önizlemesinin SCN, hedef, aday ve ön görüntü bağlarını dosya aktarımında korumasını sınar.
 * Yapay metadata ve kayıt kullanır. Açık akış yalnız test belleğinde tutulur.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class PreviewCodecTest {
    private final PreviewCodec codec=new PreviewCodec();
    private final long maximum=1024*1024;
    @Test void preservesOriginalScnCandidatesAndHashAcrossStreamRoundTrip()throws Exception {
        var original=preview();byte[] bytes=encode(original);var restored=codec.read(new ByteArrayInputStream(bytes),bytes.length);
        assertEquals(123456789,restored.targetScn());assertEquals(original.target(),restored.target());assertEquals(original.rows(),restored.rows());
        assertEquals(original.references(),restored.references());assertEquals(new PreviewHashes().preview(original),new PreviewHashes().preview(restored));
        assertEquals(List.copyOf(original.rows().keySet()),List.copyOf(restored.rows().keySet()));
    }
    @Test void rejectsChangedPreimageMetadataOrHeaderVersion()throws Exception {
        String valid=new String(encode(preview()),StandardCharsets.UTF_8);
        for(String altered:List.of(valid.replace("before-private","tampered-private"),valid.replace("SELECT","DELETE"),valid.replace("\"formatVersion\":1","\"formatVersion\":2"))) {
            var failure=assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(altered.getBytes(StandardCharsets.UTF_8)),maximum));
            assertFalse(failure.toString().contains("private"));assertNull(failure.getCause());
        }
    }
    @Test void rejectsDuplicateMissingExtraAndMalformedFrames()throws Exception {
        String valid=new String(encode(preview()),StandardCharsets.UTF_8);var lines=valid.split("\n");assertEquals(3,lines.length);
        for(String altered:List.of(lines[0]+"\n"+lines[1]+"\n"+lines[1]+"\n",lines[0]+"\n"+lines[1]+"\n",valid+lines[1]+"\n",valid.substring(0,valid.length()-1),
                valid.replaceFirst("\\{","{\"formatVersion\":1,"),valid.replace("\"match\":{","\"unknown\":\"private\",\"match\":{"))) {
            assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(altered.getBytes(StandardCharsets.UTF_8)),maximum));
        }
        assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(new byte[]{(byte)0xc3,0x28,10}),maximum));
    }
    @Test void enforcesTotalLimitAndRejectsInconsistentInMemoryMetadata()throws Exception {
        byte[] bytes=encode(preview());assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(bytes),bytes.length-1));
        assertThrows(IOException.class,()->codec.write(preview(),OutputStream.nullOutputStream(),100));
        var original=preview();var wrong=new Preview(original.packageHash(),original.profileHash(),"0".repeat(64),original.target(),original.targetScn(),original.rows(),original.approvedTriggerHashes(),original.references());
        assertThrows(IOException.class,()->codec.write(wrong,OutputStream.nullOutputStream(),maximum));
    }
    @Test void preservesCheckApprovalHashAndRejectsMissingOrChangedBinding()throws Exception {
        byte[] encoded=encode(preview("c".repeat(64)));var restored=codec.read(new ByteArrayInputStream(encoded),maximum);
        assertEquals("c".repeat(64),restored.target().tables().values().iterator().next().checkConstraintsHash());
        String document=new String(encoded,StandardCharsets.UTF_8);int end=document.indexOf('\n');var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        var header=mapper.readTree(document.substring(0,end));var table=(com.fasterxml.jackson.databind.node.ObjectNode)header.at("/tables/0");
        table.remove("checkConstraintsHash");String missing=mapper.writeValueAsString(header)+document.substring(end);
        assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(missing.getBytes(StandardCharsets.UTF_8)),maximum));
        table.put("checkConstraintsHash","d".repeat(64));String changed=mapper.writeValueAsString(header)+document.substring(end);
        assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(changed.getBytes(StandardCharsets.UTF_8)),maximum));
    }
    private byte[] encode(Preview value)throws Exception {var output=new ByteArrayOutputStream();codec.write(value,output,maximum);return output.toByteArray();}
    private Preview preview()throws Exception {return preview(null);}
    private Preview preview(String checkHash)throws Exception {
        var target=new TableId("OWNER","TARGET");
        var columns=new LinkedHashMap<String,ColumnMetadata>();
        columns.put("ID",new ColumnMetadata("ID","NUMBER",null,22,10,0,0,null,false,1,false,false,false,null,null,false,null,null));
        columns.put("NOTE",new ColumnMetadata("NOTE","VARCHAR2",null,400,null,null,100,"C",true,2,false,false,false,null,null,false,null,"BINARY"));
        var table=new TableMetadata(target,false,columns,List.of(new ConstraintMetadata("OWNER","PK_TARGET","P",List.of("ID"),true,true,false,false,null,List.of(),null)),List.of(),List.of(),true,true,Set.of(),Set.of("SELECT","UPDATE"),checkHash);
        var metadata=new MetadataSnapshot(new TargetIdentity("TGT","TGT",null,"SERVICE","USER","OWNER",19,"19","driver"),MetadataSide.TARGET,Map.of(target,table),Map.of(),List.of(),Instant.parse("2026-11-14T07:00:00Z"));
        var source=new SourceRowId(new SourceDatabaseIdentity("SRC","SRC",null),new TableId("SOURCE","TABLE_A"),key("1"));
        var candidate=new MatchCandidate(new TargetRowId(target,key("90")),new MatchRule(MatchRule.Kind.BUSINESS_KEY,"OWNER","MATCH_ID",List.of("ID")),Map.of("ID",new EncodedValue(OracleType.NUMBER,"90",null),"NOTE",new EncodedValue(OracleType.VARCHAR2,"before-private",null)));
        var match=new MatchResolution(source,MatchResolution.Status.VERIFIED,MatchResolution.Reason.BUSINESS_MATCH,List.of(candidate));
        var rows=new LinkedHashMap<SourceRowId,RowPreview>();rows.put(source,new RowPreview(match,List.of(new ColumnDiff(candidate.target(),"NOTE",new EncodedValue(OracleType.VARCHAR2,"after-private",null),candidate.preimage().get("NOTE")))));
        var second=new SourceRowId(source.source(),source.table(),key("2"));rows.put(second,new RowPreview(new MatchResolution(second,MatchResolution.Status.NONE,MatchResolution.Reason.NO_MATCH,List.of()),List.of()));
        return new Preview("a".repeat(64),"b".repeat(64),new PreviewHashes().metadata(metadata),metadata,123456789,rows,Set.of(),new ReferenceCatalog(true,Map.of(target,List.of())));
    }
    private KeyTuple key(String value){return new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,value)));}
}
