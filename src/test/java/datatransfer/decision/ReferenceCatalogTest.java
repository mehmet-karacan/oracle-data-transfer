package datatransfer.decision;

import datatransfer.model.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer unique güncelleme korumasının eksik referans keşfini yokluk kanıtı saymadığını sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class ReferenceCatalogTest {
    private final TableId parent=new TableId("OWNER","PARENT");
    @Test void completeInventoryProtectsReferencedKeysButAllowsUnreferencedUniqueColumns() {
        var fk=new ForeignKeyMetadata(new TableId("OTHER","CHILD"),"FK",List.of("CODE"),parent,List.of("CODE"),true,true,false,"NO ACTION");
        var catalog=new ReferenceCatalog(true,Map.of(parent,List.of(fk)));
        assertEquals(Set.of(List.of("CODE")),catalog.protectedUniqueKeys(table()));
    }
    @Test void partialInventoryProtectsAllUniqueKeysAndMissingTableInventoryIsRejected() {
        assertEquals(Set.of(List.of("CODE"),List.of("ALT")),new ReferenceCatalog(false,Map.of(parent,List.of())).protectedUniqueKeys(table()));
        assertThrows(IllegalArgumentException.class,()->new ReferenceCatalog(true,Map.of()).protectedUniqueKeys(table()));
    }
    private TableMetadata table() {
        return new TableMetadata(parent,false,Map.of(),List.of(unique("CODE"),unique("ALT")),List.of(),List.of(),true,true,Set.of(),Set.of());
    }
    private ConstraintMetadata unique(String column){return new ConstraintMetadata("OWNER","UQ_"+column,"U",List.of(column),true,true,false,false,null,List.of(),null);}
}
