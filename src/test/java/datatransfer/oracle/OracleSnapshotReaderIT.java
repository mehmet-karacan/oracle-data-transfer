package datatransfer.oracle;

import datatransfer.model.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer seçim okuyucusunun aynı SCN, bind ve hata davranışını gerçek Oracle ile sınar.
 * Yalnız bu testin oluşturduğu kayıtları değiştirir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OracleSnapshotReaderIT {
    private OracleTestFixture fixture;
    private OracleSession session;
    private TableMetadata table;

    @BeforeEach void setup() throws Exception {
        fixture = new OracleTestFixture();
        fixture.createTable("_SNAP", "ID NUMBER PRIMARY KEY, LABEL VARCHAR2(80), AMOUNT NUMBER(38,6)");
        fixture.execute("INSERT INTO " + fixture.qualified(fixture.table("_SNAP")) + " VALUES(1,'before',12345678901234567890.123456)");
        fixture.execute("INSERT INTO " + fixture.qualified(fixture.table("_SNAP")) + " VALUES(2,NULL,2)");
        fixture.connection().commit();
        session = new OracleSession(fixture.connection());
        table = new OracleMetadataReader().inspectTable(session,fixture.table("_SNAP")).orElseThrow();
        fixture.awaitFlashbackReady("_SNAP");
    }
    @AfterEach void cleanup() throws Exception { if(fixture!=null)fixture.close(); }

    @Test void keepsOriginalScnAfterCommittedChanges() throws Exception {
        try(var reader = OracleSnapshotReader.open(session)) {
            long scn = reader.scn(); assertTrue(scn>0);
            fixture.execute("UPDATE " + fixture.qualified(table.table()) + " SET LABEL='after' WHERE ID=1");
            fixture.connection().commit();
            var labels = new ArrayList<String>();
            reader.read(table,List.of("LABEL"),List.of(numberFilter("ID",FilterOperator.EQ,"1")),10,
                row -> labels.add(row.getString(1)));
            assertEquals(List.of("before"),labels);
            assertEquals(scn,reader.scn());
            labels.clear();
            reader.read(table,List.of("LABEL"),List.of(numberFilter("ID",FilterOperator.EQ,"1")),10,
                row -> labels.add(row.getString(1)));
            assertEquals(List.of("before"),labels);
        }
    }
    @Test void usesBoundFiltersAndPreservesDecimalPrecision() throws Exception {
        try(var reader = OracleSnapshotReader.open(session)) {
            var values = new ArrayList<String>();
            assertEquals(1,reader.read(table,List.of("AMOUNT"),List.of(numberFilter("ID",FilterOperator.IN,"1","3")),10,
                row -> values.add(row.getBigDecimal(1).toPlainString())));
            assertEquals(List.of("12345678901234567890.123456"),values);
            assertEquals(0,reader.read(table,List.of("ID"),List.of(new FilterPredicate("LABEL",FilterOperator.EQ,
                List.of(new OracleValue(OracleType.VARCHAR2,"' OR 1=1 --")))),10,row -> fail("Filter escaped bind")));
            var ids = new ArrayList<Integer>();
            reader.read(table,List.of("ID"),List.of(new FilterPredicate("LABEL",FilterOperator.IS_NULL,List.of())),10,row -> ids.add(row.getInt(1)));
            assertEquals(List.of(2),ids);
        }
    }
    @Test void stopsAtRowLimitAndRejectsInvalidProjectionAndFilters() throws Exception {
        try(var reader = OracleSnapshotReader.open(session)) {
            var seen = new ArrayList<Integer>();
            assertThrows(SelectionReadException.class,() -> reader.read(table,List.of("ID"),List.of(numberFilter("ID",FilterOperator.GT,"0")),1,
                row -> seen.add(row.getInt(1))));
            assertEquals(1,seen.size());
            assertThrows(IllegalArgumentException.class,() -> reader.read(table,List.of("NOT_PRESENT"),List.of(numberFilter("ID",FilterOperator.EQ,"1")),10,row -> fail()));
            assertThrows(IllegalArgumentException.class,() -> reader.read(table,List.of("ID"),List.of(),10,row -> fail()));
        }
    }
    @Test void failsInsteadOfFallingBackToCurrentDataWhenSnapshotInvalid() throws Exception {
        try(var reader = OracleSnapshotReader.open(session)) {
            fixture.execute("TRUNCATE TABLE " + fixture.qualified(table.table()));
            fixture.execute("INSERT INTO " + fixture.qualified(table.table()) + " VALUES(3,'new',3)");
            fixture.connection().commit();
            assertThrows(SelectionReadException.class,() -> reader.read(table,List.of("ID"),List.of(numberFilter("ID",FilterOperator.GT,"0")),10,row -> fail()));
        }
    }
    private FilterPredicate numberFilter(String column,FilterOperator operator,String... values) {
        return new FilterPredicate(column,operator,Arrays.stream(values).map(v -> new OracleValue(OracleType.NUMBER,v)).toList());
    }
}
