package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer SQL ifadelerini gerçek test tablosuna yazar ve JDBC ile kayıpsız geri okur.
 * NLS ayarları, saat dilimi örtüşmesi ve istemciye tehlikeli metinler test verisidir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OracleSqlLiteralIT {
    private OracleTestFixture fixture;private TableMetadata metadata;
    private final OracleValueCodec codec=new OracleValueCodec();
    @BeforeAll void setup()throws Exception {
        fixture=new OracleTestFixture();
        fixture.createTable("_SL","N NUMBER,V VARCHAR2(4000 BYTE),NV NVARCHAR2(2000),D DATE,TS TIMESTAMP(9),TZ TIMESTAMP(9) WITH TIME ZONE,R RAW(2000)");
        metadata=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table("_SL")).orElseThrow();
        fixture.execute("ALTER SESSION SET NLS_NUMERIC_CHARACTERS=',.'");
        fixture.execute("ALTER SESSION SET NLS_DATE_LANGUAGE=FRENCH");
        fixture.execute("ALTER SESSION SET NLS_DATE_FORMAT='DD/MM/RR'");
        fixture.execute("ALTER SESSION SET NLS_CALENDAR='Persian'");
    }
    @AfterAll void close()throws Exception {if(fixture!=null)fixture.close();}
    @Test void roundTripsNumberRangeAndFullPrecisionUnderDifferentNls()throws Exception {
        for(var text:List.of("1234567890123456789012345678901234567891","-0.000001234567890123456789","1e-130","9.99e125","0"))
            roundTrip("N",new EncodedValue(OracleType.NUMBER,text,null));
    }
    @Test void roundTripsQuotesAmpersandsUnicodeAndClientCommandText()throws Exception {
        String text="İstanbul Çağrı 😀 ' &value \\ \r\n/\nEXIT SUCCESS COMMIT\nHOST nope\n\u0000\t";
        roundTrip("V",new EncodedValue(OracleType.VARCHAR2,text,null));
        roundTrip("NV",new EncodedValue(OracleType.NVARCHAR2,text,null));
    }
    @Test void roundTripsLongTextAndRawWithoutOversizedLiteralOrLine()throws Exception {
        roundTrip("V",new EncodedValue(OracleType.VARCHAR2,"a".repeat(4000),null));
        roundTrip("NV",new EncodedValue(OracleType.NVARCHAR2,"x".repeat(255)+"😀"+"ş".repeat(1743),null));
        roundTrip("R",new EncodedValue(OracleType.RAW,"00FF".repeat(1000),null));
    }
    @Test void roundTripsDateTimestampAndBothDaylightSavingOccurrences()throws Exception {
        roundTrip("D",new EncodedValue(OracleType.DATE,"2026-02-03T04:05:06",null));
        roundTrip("TS",new EncodedValue(OracleType.TIMESTAMP,"2026-02-03T04:05:06.123456789",null));
        roundTrip("TZ",new EncodedValue(OracleType.TIMESTAMP_WITH_TIME_ZONE,"2026-10-25T02:30:00.123456789+02:00","Europe/Berlin"));
        roundTrip("TZ",new EncodedValue(OracleType.TIMESTAMP_WITH_TIME_ZONE,"2026-10-25T02:30:00.123456789+01:00","Europe/Berlin"));
        roundTrip("TZ",new EncodedValue(OracleType.TIMESTAMP_WITH_TIME_ZONE,"2026-01-01T00:00:00Z",null));
    }
    @Test void roundTripsNullWithoutTextSubstitution()throws Exception {
        roundTrip("V",new EncodedValue(OracleType.VARCHAR2,null,null));
        roundTrip("N",new EncodedValue(OracleType.NUMBER,null,null));
        roundTrip("TS",new EncodedValue(OracleType.TIMESTAMP,null,null));
    }
    @Test void roundTripsBceAndIsoYearZeroWithoutChangingEra()throws Exception {
        roundTrip("D",new EncodedValue(OracleType.DATE,"-0043-03-15T12:30:00",null));
        roundTrip("TS",new EncodedValue(OracleType.TIMESTAMP,"-0043-03-15T12:30:00.123456789",null));
        roundTrip("D",new EncodedValue(OracleType.DATE,"0000-03-15T12:30:00",null));
        roundTrip("TS",new EncodedValue(OracleType.TIMESTAMP,"0000-03-15T12:30:00.123456789",null));
    }
    private void roundTrip(String column,EncodedValue expected)throws Exception {
        String expression=new OracleSqlLiteral().render(expected,metadata.columns().get(column));
        assertTrue(expression.lines().allMatch(line->line.length()<2000));
        fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_SL"))+" (\""+column+"\") VALUES ("+expression+")");
        try(var statement=fixture.connection().prepareStatement("SELECT \""+column+"\" FROM "+fixture.qualified(fixture.table("_SL")));var row=statement.executeQuery()) {
            assertTrue(row.next());assertEquals(expected,codec.encode(row,1,metadata.columns().get(column)));assertFalse(row.next());
        } finally {fixture.connection().rollback();}
    }
}
