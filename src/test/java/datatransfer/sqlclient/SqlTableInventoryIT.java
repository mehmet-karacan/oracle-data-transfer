package datatransfer.sqlclient;

import datatransfer.oracle.OracleTestFixture;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer SQL envanter kontrolünün sonradan eklenen nesne ve ilişkileri yakalamasını sınar.
 * Yalnız kendi Oracle fixture nesnelerine DDL uygular. Kontrol bloğu veri veya şema yazmaz.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class SqlTableInventoryIT {
    @Test void rejectsNewIndexAndTriggerEvenWhenTheTableDefinitionIsUnchanged()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_TI","ID NUMBER PRIMARY KEY,V NUMBER");String table=fixture.qualified(fixture.table("_TI"));
            var before=SqlTableInventory.capture(fixture.connection(),fixture.table("_TI"),false);execute(fixture,before.render());
            fixture.createIndex("_TX","ON "+table+" (V)");changed(fixture,before);
            var indexed=SqlTableInventory.capture(fixture.connection(),fixture.table("_TI"),false);execute(fixture,indexed.render());
            fixture.createTrigger("_TT","BEFORE INSERT ON "+table+" FOR EACH ROW BEGIN :NEW.V:=1; END;");changed(fixture,indexed);
            var triggered=SqlTableInventory.capture(fixture.connection(),fixture.table("_TI"),false);execute(fixture,triggered.render());
            fixture.execute("ALTER TRIGGER "+fixture.qualified(fixture.table("_TT"))+" DISABLE");changed(fixture,triggered);
        }
    }
    @Test void rejectsNewIncomingReferenceAndChangedCompositeColumnOrder()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_TP","A NUMBER,B NUMBER,PRIMARY KEY(A,B)");String parent=fixture.qualified(fixture.table("_TP"));
            var before=SqlTableInventory.capture(fixture.connection(),fixture.table("_TP"),true);execute(fixture,before.render());
            String constraint=fixture.table("_RF").name();
            fixture.createTable("_TC","ID NUMBER PRIMARY KEY,X NUMBER,Y NUMBER,CONSTRAINT "+OracleTestFixture.quote(constraint)+" FOREIGN KEY(X,Y) REFERENCES "+parent+"(A,B)");changed(fixture,before);
            var linked=SqlTableInventory.capture(fixture.connection(),fixture.table("_TP"),true);execute(fixture,linked.render());
            String child=fixture.qualified(fixture.table("_TC"));
            fixture.execute("ALTER TABLE "+child+" DROP CONSTRAINT "+OracleTestFixture.quote(constraint));
            fixture.execute("ALTER TABLE "+child+" ADD CONSTRAINT "+OracleTestFixture.quote(constraint)+" FOREIGN KEY(Y,X) REFERENCES "+parent+"(A,B)");changed(fixture,linked);
        }
    }
    @Test void keepsQuotedTableIdentityExactWhenSessionNlsIgnoresCase()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_QA","ID NUMBER PRIMARY KEY,V NUMBER");fixture.createTable("_qa","ID NUMBER PRIMARY KEY,V NUMBER");
            fixture.execute("ALTER SESSION SET NLS_COMP=LINGUISTIC");fixture.execute("ALTER SESSION SET NLS_SORT=BINARY_CI");
            var inventory=SqlTableInventory.capture(fixture.connection(),fixture.table("_QA"),false);execute(fixture,inventory.render());
            fixture.createIndex("_QI","ON "+fixture.qualified(fixture.table("_qa"))+" (V)");execute(fixture,inventory.render());
        }
    }
    private static void changed(OracleTestFixture fixture,SqlTableInventory inventory) {
        assertEquals(20987,assertThrows(SQLException.class,()->execute(fixture,inventory.render())).getErrorCode());
    }
    private static void execute(OracleTestFixture fixture,String script)throws SQLException {
        assertTrue(script.endsWith("/\n"));fixture.execute(script.substring(0,script.length()-2));
    }
}
