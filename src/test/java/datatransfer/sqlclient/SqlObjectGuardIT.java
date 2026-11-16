package datatransfer.sqlclient;

import datatransfer.model.TableId;
import datatransfer.oracle.OracleTestFixture;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer nesne tanımı kontrolünü gerçek Oracle DDL değişiklikleriyle sınar.
 * Yalnız kendi fixture nesnelerini değiştirir. Ürün kontrolü DDL çalıştırmaz.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class SqlObjectGuardIT {
    @Test void acceptsUnchangedTableAndRejectsSameNameWithChangedColumnDefinition()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_OG","ID NUMBER PRIMARY KEY,V VARCHAR2(40 CHAR) DEFAULT 'first'");
            var guard=SqlObjectGuard.capture(fixture.connection(),"TABLE",fixture.table("_OG"));execute(fixture,guard.render());
            fixture.execute("BEGIN DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'PRETTY',FALSE); END;");
            execute(fixture,guard.render());
            fixture.execute("ALTER TABLE "+fixture.qualified(fixture.table("_OG"))+" MODIFY V DEFAULT 'second'");
            assertEquals(20986,assertThrows(SQLException.class,()->execute(fixture,guard.render())).getErrorCode());
        }
    }
    @Test void rejectsDisabledTriggerAndUnusableIndexWithoutChangingSessionTransforms()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_OS","ID NUMBER PRIMARY KEY,V NUMBER");String table=fixture.qualified(fixture.table("_OS"));
            fixture.createTrigger("_ST","BEFORE INSERT ON "+table+" FOR EACH ROW BEGIN :NEW.V:=1; END;");
            var trigger=SqlObjectGuard.capture(fixture.connection(),"TRIGGER",fixture.table("_ST"));
            fixture.execute("ALTER TRIGGER "+fixture.qualified(fixture.table("_ST"))+" DISABLE");
            assertEquals(20986,assertThrows(SQLException.class,()->execute(fixture,trigger.render())).getErrorCode());
            fixture.createIndex("_SX","ON "+table+" (V)");var index=SqlObjectGuard.capture(fixture.connection(),"INDEX",fixture.table("_SX"));
            fixture.execute("ALTER INDEX "+fixture.qualified(fixture.table("_SX"))+" UNUSABLE");
            assertEquals(20986,assertThrows(SQLException.class,()->execute(fixture,index.render())).getErrorCode());
        }
    }
    @Test void rejectsChangedTriggerAndIndexDefinitions()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_OT","ID NUMBER PRIMARY KEY,V NUMBER");String table=fixture.qualified(fixture.table("_OT"));
            fixture.createTrigger("_TR","BEFORE INSERT ON "+table+" FOR EACH ROW BEGIN :NEW.V:=1; END;");
            var trigger=SqlObjectGuard.capture(fixture.connection(),"TRIGGER",fixture.table("_TR"));execute(fixture,trigger.render());
            fixture.execute("CREATE OR REPLACE TRIGGER "+fixture.qualified(fixture.table("_TR"))+" BEFORE INSERT ON "+table+" FOR EACH ROW BEGIN :NEW.V:=2; END;");
            assertEquals(20986,assertThrows(SQLException.class,()->execute(fixture,trigger.render())).getErrorCode());
            fixture.createIndex("_IX","ON "+table+" (V)");
            var index=SqlObjectGuard.capture(fixture.connection(),"INDEX",fixture.table("_IX"));execute(fixture,index.render());
            fixture.execute("DROP INDEX "+fixture.qualified(fixture.table("_IX")));fixture.execute("CREATE UNIQUE INDEX "+fixture.qualified(fixture.table("_IX"))+" ON "+table+" (V,ID)");
            assertEquals(20986,assertThrows(SQLException.class,()->execute(fixture,index.render())).getErrorCode());
            assertThrows(IllegalArgumentException.class,()->SqlObjectGuard.capture(fixture.connection(),"PROCEDURE",new TableId(fixture.owner,"OTHER")));
        }
    }
    @Test void hashesEveryPartOfUnicodeTriggerTextWithoutPuttingTheTextInTheGuard()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_OU","ID NUMBER PRIMARY KEY,V NUMBER");String table=fixture.qualified(fixture.table("_OU"));
            String comment="ğ😀".repeat(600)+"first";
            fixture.createTrigger("_TU","BEFORE INSERT ON "+table+" FOR EACH ROW BEGIN /*"+comment+"*/ :NEW.V:=1; END;");
            var guard=SqlObjectGuard.capture(fixture.connection(),"TRIGGER",fixture.table("_TU"));execute(fixture,guard.render());
            assertFalse(guard.render().contains(comment));
            fixture.execute("CREATE OR REPLACE TRIGGER "+fixture.qualified(fixture.table("_TU"))+" BEFORE INSERT ON "+table+" FOR EACH ROW BEGIN /*"+comment.replace("first","other")+"*/ :NEW.V:=1; END;");
            assertEquals(20986,assertThrows(SQLException.class,()->execute(fixture,guard.render())).getErrorCode());
        }
    }
    private static void execute(OracleTestFixture fixture,String script)throws SQLException {
        assertTrue(script.endsWith("/\n"));fixture.execute(script.substring(0,script.length()-2));
    }
}
