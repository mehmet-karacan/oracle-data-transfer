package datatransfer.recovery;

import datatransfer.model.*;
import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.decision.*;
import datatransfer.mapping.*;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer günlük olaylarını tipli anahtar, NULL, LOB özeti ve kapalı JSON alanlarıyla sınar.
 * Gerçek veritabanına bağlanmaz. Kalıcı yazım ayrı günlük dosyası testlerinin kapsamındadır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class RunEventCodecTest {
    private final RunEventCodec codec=new RunEventCodec();
    @Test void roundTripsAllEventTypesWithoutLosingTypedImages()throws Exception {
        var source=source();var target=new TargetRowId(new TableId("T","ITEMS"),source.key());
        var decision=new RowDecision(source,DecisionAction.UPDATE,target,Set.of("NOTE"),Set.of("NOTE"));
        var values=Map.of("ID",new EncodedValue(OracleType.NUMBER,"1",null),"NOTE",new EncodedValue(OracleType.VARCHAR2,null,null),"B",new EncodedValue(OracleType.BLOB,null,null,new LobReference("target-fingerprint",2,-1,"a".repeat(64))));
        var binding=binding(List.of(decision));var mapping=new KeyMapping(binding.packageId(),source,target,DecisionAction.UPDATE,MappingState.WRITTEN,Map.of("ID",values.get("ID")));
        for(RunEvent event:List.of(new RunEvent.Header(binding),new RunEvent.Decisions(List.of(decision)),new RunEvent.State(RunState.DECIDED),
            new RunEvent.Allocation(new AllocationResult(source,Map.of("ID",values.get("ID")),Set.of())),new RunEvent.BeforeImage(source,target,values),new RunEvent.RowResult(mapping,values))) {
            assertEquals(event,codec.decode(codec.encode(event)));
        }
    }
    @Test void refusesUnknownMissingDuplicateCoercedAndMalformedFields()throws Exception {
        String valid=new String(codec.encode(new RunEvent.State(RunState.READY_TO_COMMIT)),StandardCharsets.UTF_8);
        for(String invalid:List.of(valid.replace("READY_TO_COMMIT","unknown"),valid.replace("READY_TO_COMMIT","0"),valid.replace("\"READY_TO_COMMIT\"","0"),
            valid.replace("\"state\":","\"extra\":true,\"state\":"),valid.replace("\"state\":\"READY_TO_COMMIT\"",""),
            valid.replace("\"state\":","\"state\":\"COMMITTED\",\"state\":"),valid+" {}",valid.replace("STATE","UNRECOGNIZED")))
            assertThrows(IOException.class,()->codec.decode(invalid.getBytes(StandardCharsets.UTF_8)),invalid);
        assertThrows(IOException.class,()->codec.decode(new byte[]{(byte)0xC3,0x28}));
        assertThrows(IOException.class,()->codec.decode(new byte[4*1024*1024+1]));
    }
    @Test void refusesNestedUnknownFieldsAndNullCollections()throws Exception {
        var event=new RunEvent.Decisions(List.of(new RowDecision(source(),DecisionAction.INSERT_PRESERVE,null,Set.of(),Set.of())));
        String valid=new String(codec.encode(event),StandardCharsets.UTF_8);
        for(String invalid:List.of(valid.replace("\"updateColumns\":[]","\"updateColumns\":null"),
            valid.replace("\"databaseName\":","\"unexpected\":true,\"databaseName\":"),
            valid.replace("\"columns\":[\"ID\"]","\"columns\":[1]"),valid.replace("\"nullOverwriteColumns\":[]", "\"nullOverwriteColumns\":[\"X\",\"X\"]")))
            assertThrows(IOException.class,()->codec.decode(invalid.getBytes(StandardCharsets.UTF_8)));
    }
    @Test void errorsAndEventSummariesDoNotExposeValues()throws Exception {
        var value=new EncodedValue(OracleType.VARCHAR2,"confidential-value",null);
        var event=new RunEvent.BeforeImage(source(),new TargetRowId(new TableId("T","ITEMS"),source().key()),Map.of("NOTE",value));
        assertFalse(event.toString().contains("confidential-value"));
        byte[] huge=codec.encode(new RunEvent.BeforeImage(source(),event.target(),Map.of("NOTE",new EncodedValue(OracleType.VARCHAR2,"x".repeat(1_048_576),null))));
        assertTrue(huge.length>1_048_576);
        var error=assertThrows(IOException.class,()->codec.encode(new RunEvent.BeforeImage(source(),event.target(),Map.of("NOTE",new EncodedValue(OracleType.VARCHAR2,"x".repeat(4*1024*1024),null)))));
        assertNull(error.getCause());assertFalse(error.toString().contains("confidential-value"));
    }
    static SourceRowId source(){return new SourceRowId(new SourceDatabaseIdentity("source","source",null),new TableId("S","ITEMS"),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,"1"))));}
    static RunBinding binding(List<RowDecision> rows)throws Exception {
        var target=new TargetIdentity("target","target",null,"service","USER","T",19,"19.0","23");
        var decisions=new DecisionSet(1,1,"a".repeat(64),"b".repeat(64),"c".repeat(64),target,rows);
        return new RunBinding(1,UUID.randomUUID(),UUID.randomUUID(),decisions.packageHash(),decisions.profileHash(),decisions.previewHash(),"d".repeat(64),new DecisionHashes().hash(decisions),"e".repeat(64),target,1,rows.size());
    }
}
