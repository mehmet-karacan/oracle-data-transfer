package datatransfer.conflict;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer anahtar sorgularında pseudo collation değerlerinin oturum NLS ayarına bağımlı kalmasını önler.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class ConstraintCollationTest {
    @Test void pseudoCollationsUseTheStaticConstraintVariant() {
        for(String name:new String[]{"USING_NLS_COMP","USING_NLS_SORT","USING_NLS_SORT_CS"})assertEquals("BINARY",TargetSnapshotReader.constraintCollation(name));
        assertEquals("BINARY_CI",TargetSnapshotReader.constraintCollation("USING_NLS_COMP_CI"));
        assertEquals("BINARY_AI",TargetSnapshotReader.constraintCollation("USING_NLS_COMP_AI"));
        assertEquals("TURKISH",TargetSnapshotReader.constraintCollation("TURKISH"));
    }
    @Test void unknownPseudoCollationsAndSqlFragmentsAreRejected() {
        assertThrows(IllegalArgumentException.class,()->TargetSnapshotReader.constraintCollation("USING_UNKNOWN"));
        assertThrows(IllegalArgumentException.class,()->TargetSnapshotReader.constraintCollation("BINARY OR 1=1"));
    }
}
