package datatransfer.sqlclient;

import datatransfer.oracle.OracleTestFixture;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer tablo envanterini gerçek SQLPlus ve SQLcl süreçlerinde NLS etkisine karşı sınar.
 * Başka tırnaklı tablonun indeksini dışarıda tutar ve seçilen tabloya yeni trigger gelince durur.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class SqlClientTableInventoryIT {
    @TempDir Path directory;
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void observesOnlyTheExactTableAndRejectsANewTrigger(ClientExecutable.Kind kind)throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_NA","ID NUMBER PRIMARY KEY,V NUMBER");fixture.createTable("_na","ID NUMBER PRIMARY KEY,V NUMBER");
            var inventory=SqlTableInventory.capture(fixture.connection(),fixture.table("_NA"),false);
            try(var channel=SqlClientTestSupport.open(kind,directory)) {
                String marker="ODT_"+UUID.randomUUID().toString().replace("-","");
                String ready="SELECT '"+marker+"' FROM DUAL;\n";
                channel.exchange("ALTER SESSION SET NLS_COMP=LINGUISTIC;\nALTER SESSION SET NLS_SORT=BINARY_CI;\n"+inventory.render()+ready,marker);
                fixture.createIndex("_NX","ON "+fixture.qualified(fixture.table("_na"))+" (V)");channel.exchange(inventory.render()+ready,marker);
                fixture.createTrigger("_NT","BEFORE INSERT ON "+fixture.qualified(fixture.table("_NA"))+" FOR EACH ROW BEGIN :NEW.V:=1; END;");
                assertThrows(IOException.class,()->channel.exchange(inventory.render()+ready,marker));
            }
        }
    }
}
