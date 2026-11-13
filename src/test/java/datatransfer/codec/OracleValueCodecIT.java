package datatransfer.codec;

import datatransfer.model.*;
import datatransfer.oracle.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Skaler payload değerlerini gerçek Oracle'dan okuyup ayrı test tablosuna yazar ve geri karşılaştırır.
 * NUMBER hassasiyetini, Unicode veriyi ve saat dilimi bölgesini kaybetmemelidir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OracleValueCodecIT {
    private OracleTestFixture fixture;
    private TableMetadata metadata;
    private final OracleValueCodec codec=new OracleValueCodec();
    private final List<String> names=List.of("N","V","NV","C","NC","D","TS","TZ","R");
    @BeforeAll void setup() throws Exception {
        fixture=new OracleTestFixture();
        String columns="ID NUMBER PRIMARY KEY,N NUMBER,V VARCHAR2(80 CHAR),NV NVARCHAR2(80),C CHAR(6 CHAR),NC NCHAR(6),D DATE,TS TIMESTAMP(9),TZ TIMESTAMP(9) WITH TIME ZONE,R RAW(16)";
        fixture.createTable("_CS",columns);fixture.createTable("_CT",columns);
        fixture.execute("INSERT INTO "+q("_CS")+" VALUES(1,1234567890123456789012345678901234567891,'İstanbul',N'Çağrı 😀','ab',N'şç',"
            +"TO_DATE('2026-02-03 04:05:06','YYYY-MM-DD HH24:MI:SS'),TIMESTAMP '2026-02-03 04:05:06.123456789',"
            +"TO_TIMESTAMP_TZ('2026-07-03 04:05:06.123456789 Europe/Berlin','YYYY-MM-DD HH24:MI:SS.FF9 TZR'),HEXTORAW('00FFAA'))");
        fixture.execute("INSERT INTO "+q("_CS")+" (ID) VALUES(2)");
        fixture.execute("INSERT INTO "+q("_CS")+" (ID,TZ) VALUES(3,TO_TIMESTAMP_TZ('2026-10-25 02:30:00 Europe/Berlin CEST','YYYY-MM-DD HH24:MI:SS TZR TZD'))");
        fixture.execute("INSERT INTO "+q("_CS")+" (ID,TZ) VALUES(4,TO_TIMESTAMP_TZ('2026-10-25 02:30:00 Europe/Berlin CET','YYYY-MM-DD HH24:MI:SS TZR TZD'))");
        fixture.connection().commit();
        metadata=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table("_CS")).orElseThrow();
    }
    @AfterAll void cleanup() throws Exception { if(fixture!=null)fixture.close(); }
    @Test void roundTripsSupportedScalarOracleTypesAndZoneRegion() throws Exception {
        var encoded=read("_CS",1);
        assertEquals("1234567890123456789012345678901234567891",encoded.get("N").value());
        assertEquals("Europe/Berlin",encoded.get("TZ").zoneId());
        assertEquals("2026-07-03T04:05:06.123456789+02:00",encoded.get("TZ").value());
        write(1,encoded);
        assertEquals(encoded,read("_CT",1));
        try(var statement=fixture.connection().prepareStatement("SELECT TO_CHAR(TZ,'TZR'),TO_CHAR(TS,'FF9') FROM "+q("_CT")+" WHERE ID=1");var rows=statement.executeQuery()) {
            assertTrue(rows.next());assertEquals("europe/berlin",rows.getString(1).toLowerCase(Locale.ROOT));assertEquals("123456789",rows.getString(2));
        }
        fixture.connection().rollback();
    }
    @Test void preservesTypedNullsAndOracleCharPadding() throws Exception {
        var encoded=read("_CS",2);assertTrue(encoded.values().stream().allMatch(value->value.value()==null));
        write(2,encoded);assertEquals(encoded,read("_CT",2));
        assertEquals("ab    ",read("_CS",1).get("C").value());fixture.connection().rollback();
    }
    @Test void preservesBothOccurrencesOfAmbiguousDaylightSavingTime() throws Exception {
        var summer=read("_CS",3);var winter=read("_CS",4);
        assertEquals("2026-10-25T02:30+02:00",summer.get("TZ").value());
        assertEquals("2026-10-25T02:30+01:00",winter.get("TZ").value());
        write(3,summer);write(4,winter);
        assertEquals(summer,read("_CT",3));assertEquals(winter,read("_CT",4));fixture.connection().rollback();
    }
    @Test void rejectsLossyPrecisionAndMismatchedTypesBeforeBinding() throws Exception {
        fixture.createTable("_CL","N NUMBER(3,1),TS TIMESTAMP(3),V VARCHAR2(3 CHAR)");
        var narrow=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table("_CL")).orElseThrow();
        assertThrows(IllegalArgumentException.class,()->codec.decode(new EncodedValue(OracleType.NUMBER,"12.34",null),narrow.columns().get("N")));
        assertThrows(IllegalArgumentException.class,()->codec.decode(new EncodedValue(OracleType.NUMBER,"123.4",null),narrow.columns().get("N")));
        assertThrows(IllegalArgumentException.class,()->codec.decode(new EncodedValue(OracleType.TIMESTAMP,"2026-01-02T03:04:05.1234",null),narrow.columns().get("TS")));
        assertThrows(IllegalArgumentException.class,()->codec.decode(new EncodedValue(OracleType.VARCHAR2,"abcd",null),narrow.columns().get("V")));
        assertThrows(IllegalArgumentException.class,()->codec.decode(new EncodedValue(OracleType.VARCHAR2,"12",null),narrow.columns().get("N")));
        assertThrows(IllegalArgumentException.class,()->codec.decode(new EncodedValue(OracleType.TIMESTAMP_WITH_TIME_ZONE,"2026-07-03T04:05:06+01:00","Europe/Berlin"),metadata.columns().get("TZ")));
    }
    @Test void rejectsSupplementaryNationalTextBeyondDeclaredLength() throws Exception {
        fixture.createTable("_CN","N NVARCHAR2(1),C NCHAR(1)");
        var narrow=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table("_CN")).orElseThrow();
        assertThrows(IllegalArgumentException.class,()->codec.decode(new EncodedValue(OracleType.NVARCHAR2,"😀",null),narrow.columns().get("N")));
        assertThrows(IllegalArgumentException.class,()->codec.decode(new EncodedValue(OracleType.NCHAR,"😀",null),narrow.columns().get("C")));
    }
    @Test void rejectsByteOverflowBeforeExecutingInsert() throws Exception {
        fixture.createTable("_CB","V VARCHAR2(3 BYTE)");
        var narrow=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table("_CB")).orElseThrow();
        try(var insert=fixture.connection().prepareStatement("INSERT INTO "+q("_CB")+" VALUES(?)");
            var bind=codec.decode(new EncodedValue(OracleType.VARCHAR2,"😀",null),narrow.columns().get("V"))) {
            assertThrows(IllegalArgumentException.class,()->bind.bind(insert,1));
        }
        assertThrows(IllegalArgumentException.class,()->codec.decode(new EncodedValue(OracleType.VARCHAR2,"😀",null),narrow.columns().get("V"),fixture.connection(),new MemoryLobStore(),1024));
    }
    private Map<String,EncodedValue> read(String suffix,int id) throws Exception {
        var values=new LinkedHashMap<String,EncodedValue>();
        try(var statement=fixture.connection().prepareStatement("SELECT "+String.join(",",names)+" FROM "+q(suffix)+" WHERE ID=?")) {
            statement.setInt(1,id);
            try(var row=statement.executeQuery()) { assertTrue(row.next());for(int i=0;i<names.size();i++)values.put(names.get(i),codec.encode(row,i+1,metadata.columns().get(names.get(i)))); }
        }
        return values;
    }
    private void write(int id,Map<String,EncodedValue> values) throws Exception {
        try(var statement=fixture.connection().prepareStatement("INSERT INTO "+q("_CT")+" VALUES("+String.join(",",Collections.nCopies(10,"?"))+")")) {
            statement.setInt(1,id);
            for(int i=0;i<names.size();i++)try(var bind=codec.decode(values.get(names.get(i)),metadata.columns().get(names.get(i)))) { bind.bind(statement,i+2); }
            assertEquals(1,statement.executeUpdate());
        }
    }
    private String q(String suffix) { return fixture.qualified(fixture.table(suffix)); }
}
