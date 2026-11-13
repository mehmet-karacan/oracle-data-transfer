package datatransfer.codec;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.selection.*;
import org.junit.jupiter.api.*;
import java.io.*;
import java.util.*;
import static datatransfer.oracle.OracleTestFixture.column;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Gerçek Oracle seçimini maskelenmiş NDJSON ve LOB akışına çevirerek toplam boyut ve metadata kontrolünü sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class PayloadEncoderIT {
    private OracleTestFixture fixture;
    private OracleSession session;
    @BeforeEach void setup()throws Exception {
        fixture=new OracleTestFixture();session=new OracleSession(fixture.connection());
        fixture.createTable("_PAY","ID NUMBER PRIMARY KEY, SECRET VARCHAR2(1000 CHAR), PAYLOAD BLOB");
        for(int id:List.of(1,2))fixture.execute("INSERT INTO "+q()+" VALUES("+id+",RPAD('secret-original-',200,'x'),HEXTORAW(RPAD('AB',1200,'AB')))");
        fixture.connection().commit();fixture.awaitFlashbackReady("_PAY");
    }
    @AfterEach void cleanup()throws Exception{if(fixture!=null)fixture.close();}
    @Test void exportsOnlyMaskedPayloadAndDoesNotReadMaskedLobIntoStore()throws Exception {
        var store=new MemoryLobStore();var exported=new ArrayList<RowEnvelope>();var bytes=new ByteArrayOutputStream();
        try(var selection=select(profile(true,null))) {
            var summary=new PayloadEncoder().encode(selection,store,(row,data)->{exported.add(row);bytes.write(data);});
            assertEquals(2,summary.rowCount());assertEquals(0,summary.lobCount());assertEquals(bytes.size(),summary.byteCount());assertTrue(store.data.isEmpty());
            assertFalse(bytes.toString(java.nio.charset.StandardCharsets.UTF_8).contains("secret-original"));
            for(var row:exported){assertEquals("hidden",row.values().get("SECRET").value());assertNull(row.values().get("PAYLOAD").lob());}
        }
    }
    @Test void countsLobAndNdjsonBytesTogetherAndRejectsOverflow()throws Exception {
        var store=new MemoryLobStore();var encoded=new ByteArrayOutputStream();
        try(var selection=select(profile(false,null))) {
            var summary=new PayloadEncoder().encode(selection,store,(row,data)->encoded.write(data));
            assertEquals(2,summary.lobCount());assertEquals(encoded.size()+1200,summary.byteCount());
        }
        var limits=new TransferLimits(10,2048,1024,1024,1024);
        try(var selection=select(profile(false,limits))) {
            assertEquals(2,selection.rows().size());
            assertThrows(java.sql.SQLException.class,()->new PayloadEncoder().encode(selection,new MemoryLobStore(),(row,data)->{}));
            assertThrows(IllegalStateException.class,selection::rows);
        }
    }
    @Test void rejectsSourceDdlAfterLastRowInsteadOfPublishingCompletedSummary()throws Exception {
        try(var selection=select(profile(true,null))) {
            var count=new java.util.concurrent.atomic.AtomicInteger();
            assertThrows(IllegalArgumentException.class,()->new PayloadEncoder().encode(selection,new MemoryLobStore(),(row,data)->{
                if(count.incrementAndGet()==2)try{fixture.execute("ALTER TABLE "+q()+" MODIFY SECRET DEFAULT 'changed'");}catch(java.sql.SQLException error){throw new IOException("Fixture DDL başarısız.");}
            }));
            assertThrows(IllegalStateException.class,selection::rows);
        }
    }
    @Test void padsMaskedByteCharAndNationalCharUsingSourceSemantics()throws Exception {
        fixture.execute("ALTER TABLE "+q()+" ADD (C CHAR(4 BYTE),NC NCHAR(3))");fixture.awaitFlashbackReady("_PAY");
        var table=fixture.profileTable("_PAY",List.of("ID"),List.of(column("ID",OracleType.NUMBER,false,true),
            new ColumnRule("C",OracleType.CHAR,true,true,true,false,new OracleValue(OracleType.CHAR,"ş")),
            new ColumnRule("NC",OracleType.NCHAR,true,true,true,false,new OracleValue(OracleType.NCHAR,"😀"))));
        var profile=new Profile(1,"char-mask",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())),List.of(),null);
        var values=new ArrayList<RowEnvelope>();
        try(var selection=select(profile)) {
            new PayloadEncoder().encode(selection,new MemoryLobStore(),(row,bytes)->values.add(row));
        }
        assertEquals(2,values.size());
        for(var row:values){assertEquals("ş  ",row.values().get("C").value());assertEquals("😀 ",row.values().get("NC").value());}
    }
    private Profile profile(boolean mask,TransferLimits limits) {
        var table=fixture.profileTable("_PAY",List.of("ID"),List.of(column("ID",OracleType.NUMBER,false,true),
            new ColumnRule("SECRET",OracleType.VARCHAR2,true,true,mask,false,mask?new OracleValue(OracleType.VARCHAR2,"hidden"):null),
            new ColumnRule("PAYLOAD",OracleType.BLOB,true,true,mask,false)));
        return new Profile(1,"payload-test",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())),List.of(),limits);
    }
    private SelectionResult select(Profile profile)throws Exception{return new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile));}
    private String q(){return fixture.qualified(fixture.table("_PAY"));}
}
