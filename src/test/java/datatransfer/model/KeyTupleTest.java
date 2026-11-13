package datatransfer.model;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer anahtarlarında sayısal eşitliği ve birleşik kolon sırasını sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class KeyTupleTest {
    @org.junit.jupiter.api.Test void preservesOracleBaseHundredPrecisionWithoutAcceptingRoundedValues() {
        String fortyDigits="12."+"3".repeat(38);
        assertEquals(fortyDigits,new OracleValue(OracleType.NUMBER,fortyDigits).value());
        assertThrows(IllegalArgumentException.class,()->new OracleValue(OracleType.NUMBER,"1."+"2".repeat(39)));
    }
    @Test void treatsEquivalentDecimalKeysAsEqual() {
        var first = new KeyTuple(List.of("ID"), List.of(new OracleValue(OracleType.NUMBER, "1.00")));
        var second = new KeyTuple(List.of("ID"), List.of(new OracleValue(OracleType.NUMBER, "1")));
        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }
    @Test void preservesColumnOrderAndType() {
        var first = new KeyTuple(List.of("A", "B"), List.of(new OracleValue(OracleType.NUMBER, "1"), new OracleValue(OracleType.NUMBER, "2")));
        var second = new KeyTuple(List.of("B", "A"), first.values());
        assertNotEquals(first, second);
        assertNotEquals(new OracleValue(OracleType.NUMBER, "1"), new OracleValue(OracleType.VARCHAR2, "1"));
    }
    @Test void rejectsNullKeyAndDifferentArity() {
        assertThrows(IllegalArgumentException.class, () -> new KeyTuple(List.of("ID"), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new KeyTuple(List.of("ID"), List.of(new OracleValue(OracleType.VARCHAR2, null))));
    }
    @Test void rejectsUnboundedNumericExponent() {
        assertThrows(IllegalArgumentException.class, () -> new OracleValue(OracleType.NUMBER, "1e100000000"));
    }
    @Test void normalizesEquivalentDateKeys() {
        var a = new KeyTuple(List.of("CREATED_AT"), List.of(new OracleValue(OracleType.DATE, "2026-11-14T00:00")));
        var b = new KeyTuple(List.of("CREATED_AT"), List.of(new OracleValue(OracleType.DATE, "2026-11-14T00:00:00")));
        assertEquals(a, b); assertEquals(a.hashCode(), b.hashCode());
    }
    @Test void normalizesEquivalentTimestampFractions() {
        var a = new KeyTuple(List.of("CREATED_AT"), List.of(new OracleValue(OracleType.TIMESTAMP, "2026-11-14T00:00:00.1")));
        var b = new KeyTuple(List.of("CREATED_AT"), List.of(new OracleValue(OracleType.TIMESTAMP, "2026-11-14T00:00:00.100000000")));
        assertEquals(a, b); assertEquals(a.hashCode(), b.hashCode());
    }
    @Test void comparesZonedInstantsWhileRetainingOffsets() {
        var a = new OracleValue(OracleType.TIMESTAMP_WITH_TIME_ZONE, "2026-11-14T03:00:00+03:00");
        var b = new OracleValue(OracleType.TIMESTAMP_WITH_TIME_ZONE, "2026-11-14T00:00:00Z");
        assertEquals(a, b); assertEquals(a.hashCode(), b.hashCode());
        assertTrue(a.value().endsWith("+03:00"));
        assertTrue(b.value().endsWith("Z"));
    }
    @Test void rejectsEmptyRawKey() {
        assertThrows(IllegalArgumentException.class,
            () -> new KeyTuple(List.of("ID"), List.of(new OracleValue(OracleType.RAW, ""))));
    }
}
