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
}

