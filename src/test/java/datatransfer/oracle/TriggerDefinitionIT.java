package datatransfer.oracle;

import datatransfer.model.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer trigger özetinin gövde dışındaki koşul ve sıra değişikliklerini izlemesini sınar.
 * Yalnız fixture'ın oluşturduğu Oracle trigger tanımları değiştirilir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class TriggerDefinitionIT {
    @Test void unchangedBodyDoesNotHideWhenClauseOrFollowsChanges()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_TD","ID NUMBER PRIMARY KEY");
            String table=fixture.qualified(fixture.table("_TD"));
            fixture.createTrigger("_A","BEFORE INSERT ON "+table+" FOR EACH ROW BEGIN NULL; END;");
            fixture.createTrigger("_B","BEFORE INSERT ON "+table+" FOR EACH ROW BEGIN NULL; END;");
            String prefix="BEFORE INSERT ON "+table+" FOR EACH ROW ";
            fixture.createTrigger("_C",prefix+"BEGIN NULL; END;");
            var definition=fixture.profileTable("_TD",List.of("ID"),List.of(OracleTestFixture.column("ID",OracleType.NUMBER,false,true)));
            var profile=fixture.profile(List.of(definition),List.of());var reader=new OracleMetadataReader();var session=new OracleSession(fixture.connection());
            var original=reader.inspect(session,profile,MetadataSide.TARGET).tables().get(definition.table()).triggers().stream().filter(t->t.name().equals(fixture.table("_C").name())).findFirst().orElseThrow();
            fixture.execute("CREATE OR REPLACE TRIGGER "+fixture.qualified(fixture.table("_C"))+" "+prefix+"WHEN (NEW.ID > 1) BEGIN NULL; END;");
            var conditional=reader.inspect(session,profile,MetadataSide.TARGET).tables().get(definition.table()).triggers().stream().filter(t->t.name().equals(original.name())).findFirst().orElseThrow();
            assertNotEquals(original.bodyHash(),conditional.bodyHash(),"WHEN değişikliği eski onayı geçersiz kılmalıdır.");
            fixture.execute("CREATE OR REPLACE TRIGGER "+fixture.qualified(fixture.table("_C"))+" "+prefix+"FOLLOWS "+fixture.qualified(fixture.table("_A"))+" BEGIN NULL; END;");
            var firstOrder=reader.inspect(session,profile,MetadataSide.TARGET).tables().get(definition.table()).triggers().stream().filter(t->t.name().equals(original.name())).findFirst().orElseThrow();
            fixture.execute("CREATE OR REPLACE TRIGGER "+fixture.qualified(fixture.table("_C"))+" "+prefix+"FOLLOWS "+fixture.qualified(fixture.table("_B"))+" BEGIN NULL; END;");
            var secondOrder=reader.inspect(session,profile,MetadataSide.TARGET).tables().get(definition.table()).triggers().stream().filter(t->t.name().equals(original.name())).findFirst().orElseThrow();
            assertNotEquals(firstOrder.bodyHash(),secondOrder.bodyHash(),"FOLLOWS değişikliği eski onayı geçersiz kılmalıdır.");
        }
    }
}
