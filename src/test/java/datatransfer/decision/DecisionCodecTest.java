package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.conflict.TargetRowId;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer karar akışının sürüm, boyut ve kapalı alan doğrulamasını bellekte sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class DecisionCodecTest {
    private final DecisionCodec codec=new DecisionCodec();
    private final long limit=1_048_576;
    @Test void roundTripsTypedCompositeKeysAndExplicitNullPermissions()throws Exception {
        var expected=decisions();var bytes=encode(expected);var actual=codec.read(new ByteArrayInputStream(bytes),limit);
        assertEquals(expected,actual);assertEquals("özel değer",actual.rows().getFirst().source().key().values().get(1).value());
        assertEquals(Set.of("NOTE"),actual.rows().getFirst().nullOverwriteColumns());
        assertEquals(new DecisionHashes().hash(expected),new DecisionHashes().hash(actual));
    }
    @Test void rejectsMissingUnknownDuplicateAndCoercedHeaderFields()throws Exception {
        String valid=text();
        for(String invalid:List.of(valid.replace("\"formatVersion\":1","\"formatVersion\":2"),valid.replace("\"revision\":7","\"revision\":\"7\""),
            valid.replace("\"revision\":7,",""),valid.replace("\"revision\":7","\"revision\":7,\"revision\":7"),
            valid.replace("\"revision\":7","\"revision\":7,\"password\":\"hidden-secret\""),valid.replace("\"rowCount\":1","\"rowCount\":100001")))reject(invalid);
    }
    @Test void rejectsRowFieldCoercionsDuplicateColumnsAndUnknownActions()throws Exception {
        String valid=text();
        for(String invalid:List.of(valid.replace("\"UPDATE\"","0"),valid.replace("\"UPDATE\"","\"UPSERT\""),valid.replace("\"NOTE\"]","\"NOTE\",\"NOTE\"]"),
            valid.replace("\"nullOverwriteColumns\":[\"NOTE\"]","\"nullOverwriteColumns\":null"),valid.replace("\"value\":\"42\"","\"value\":42"),
            valid.replace("\"action\":\"UPDATE\"","\"action\":\"UPDATE\",\"extra\":true"),valid.replace("\"owner\":\"APP\"","\"owner\":null")))reject(invalid);
    }
    @Test void rejectsTruncationTrailingRowsAndTrailingJsonTokens()throws Exception {
        String valid=text();String row=valid.substring(valid.indexOf('\n')+1);
        for(String invalid:List.of(valid.substring(0,valid.length()-1),valid.substring(0,valid.indexOf('\n')+1),valid+row,valid.replaceFirst("\n"," {}\n")))reject(invalid);
    }
    @Test void rejectsDuplicateSourceDecisionsEvenWhenCountAgrees()throws Exception {
        String valid=text();reject(valid.replace("\"rowCount\":1","\"rowCount\":2")+valid.substring(valid.indexOf('\n')+1));
    }
    @Test void enforcesExactTotalByteBudgetForReadAndWrite()throws Exception {
        byte[] valid=encode(decisions());
        assertEquals(decisions(),codec.read(new ByteArrayInputStream(valid),valid.length));
        assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(valid),valid.length-1));
        var output=new ByteArrayOutputStream();codec.write(decisions(),output,valid.length);assertArrayEquals(valid,output.toByteArray());
        assertThrows(IOException.class,()->codec.write(decisions(),new ByteArrayOutputStream(),valid.length-1));
        assertThrows(IllegalArgumentException.class,()->codec.read(new ByteArrayInputStream(valid),0));
    }
    @Test void rejectsInvalidUtf8AndDoesNotExposeInputInException()throws Exception {
        byte[] valid=encode(decisions());valid[0]=(byte)0xff;
        assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(valid),limit));
        var error=assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream("hidden-secret\n".getBytes(StandardCharsets.UTF_8)),limit));
        assertFalse(error.toString().contains("hidden-secret"));assertNull(error.getCause());
    }
    @Test void supportsEmptyDraftAndLeavesBorrowedStreamsOpen()throws Exception {
        var original=decisions();var empty=new DecisionSet(1,7,original.packageHash(),original.profileHash(),original.previewHash(),original.target(),List.of());
        var output=new ByteArrayOutputStream(){@Override public void close(){fail("Borrowed output was closed");}};
        codec.write(empty,output,limit);
        var input=new ByteArrayInputStream(output.toByteArray()){@Override public void close(){fail("Borrowed input was closed");}};
        assertEquals(empty,codec.read(input,limit));
    }
    @Test void rejectsOneOversizedDecisionEvenWithinTotalBudget()throws Exception {
        String oversized=text().replace("özel değer","x".repeat(1_048_576));
        assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(oversized.getBytes(StandardCharsets.UTF_8)),1_073_741_824));
        var original=decisions();var row=original.rows().getFirst();var id=new SourceRowId(row.source().source(),row.source().table(),
            new KeyTuple(List.of("CODE"),List.of(new OracleValue(OracleType.VARCHAR2,"x".repeat(1_048_576)))));
        var large=new DecisionSet(1,7,original.packageHash(),original.profileHash(),original.previewHash(),original.target(),
            List.of(new RowDecision(id,DecisionAction.SKIP_EXCLUDE,null,Set.of(),Set.of())));
        assertThrows(IOException.class,()->codec.write(large,new ByteArrayOutputStream(),1_073_741_824));
    }
    private DecisionSet decisions() {
        var key=new KeyTuple(List.of("ID","CODE"),List.of(new OracleValue(OracleType.NUMBER,"42"),new OracleValue(OracleType.VARCHAR2,"özel değer")));
        var source=new SourceRowId(new SourceDatabaseIdentity("SOURCE","DB","PDB"),new TableId("APP","SOURCE_ROWS"),key);
        var target=new TargetIdentity("TARGET","DB","PDB","SERVICE","APP","APP",19,"19.0","jdbc");
        return new DecisionSet(1,7,"a".repeat(64),"b".repeat(64),"c".repeat(64),target,List.of(new RowDecision(source,DecisionAction.UPDATE,
            new TargetRowId(new TableId("APP","TARGET_ROWS"),key),Set.of("NOTE"),Set.of("NOTE"))));
    }
    private byte[] encode(DecisionSet value)throws Exception {var output=new ByteArrayOutputStream();codec.write(value,output,limit);return output.toByteArray();}
    private String text()throws Exception{return new String(encode(decisions()),StandardCharsets.UTF_8);}
    private void reject(String value){assertThrows(IOException.class,()->codec.read(new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)),limit));}
}
