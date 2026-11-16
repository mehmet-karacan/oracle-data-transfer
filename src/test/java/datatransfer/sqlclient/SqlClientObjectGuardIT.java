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
 * Oracle Data Transfer nesne tanımı kontrolünü gerçek SQLPlus ve SQLcl oturumlarında sınar.
 * Aynı tabloyu kabul eder ve kendi fixture tablosunun tanımı değişince istemci adımını durdurur.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class SqlClientObjectGuardIT {
    @TempDir Path directory;
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void refusesChangedTableDefinitionInBothNativeClients(ClientExecutable.Kind kind)throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_ON","ID NUMBER PRIMARY KEY,V NUMBER DEFAULT 1");
            var guard=SqlObjectGuard.capture(fixture.connection(),"TABLE",fixture.table("_ON"));
            try(var channel=SqlClientTestSupport.open(kind,directory)) {
                String marker="ODT_"+UUID.randomUUID().toString().replace("-","");
                channel.exchange(guard.render()+"SELECT '"+marker+"' FROM DUAL;\n",marker);
                fixture.execute("ALTER TABLE "+fixture.qualified(fixture.table("_ON"))+" MODIFY V DEFAULT 2");
                assertThrows(IOException.class,()->channel.exchange(guard.render()+"SELECT '"+marker+"' FROM DUAL;\n",marker));
            }
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT COUNT(*) FROM "+fixture.qualified(fixture.table("_ON")))) {
                assertTrue(rows.next());assertEquals(0,rows.getInt(1));
            }
        }
    }
}
