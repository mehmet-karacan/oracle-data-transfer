package datatransfer.oracle;

import org.junit.jupiter.api.Test;
import java.lang.reflect.*;
import java.sql.Connection;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer boş heap tabloların ertelenmiş segment engelini yalnız SELECT ile keşfetmesini sınar.
 * Test kendi immediate ve deferred tablolarını oluşturur. Ürün okuyucusu segment ayırmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OracleSegmentReadinessIT {
    @Test void distinguishesMaterializedAndDeferredTablesWithoutAllocatingAnything()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTableWithImmediateSegments("_I","ID NUMBER PRIMARY KEY");fixture.createTableWithDeferredSegments("_D","ID NUMBER PRIMARY KEY");
            var connection=(Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args)->{
                if(method.getName().equals("prepareStatement"))assertTrue(((String)args[0]).startsWith("SELECT "));
                assertNotEquals("createStatement",method.getName());assertNotEquals("commit",method.getName());assertNotEquals("rollback",method.getName());
                try{return method.invoke(fixture.connection(),args);}catch(InvocationTargetException error){throw error.getCause();}
            });
            var session=new OracleSession(connection);var reader=new OracleSegmentReadiness();
            assertTrue(reader.inspect(session,List.of(fixture.table("_I"))).valid());
            var report=reader.inspect(session,List.of(fixture.table("_D")));assertFalse(report.valid());assertEquals("TARGET_SEGMENT_NOT_READY",report.issues().getFirst().code());
            try(var query=fixture.connection().prepareStatement("SELECT SEGMENT_CREATED FROM ALL_TABLES WHERE OWNER=? AND TABLE_NAME=?")) {
                query.setString(1,fixture.owner);query.setString(2,fixture.table("_D").name());try(var rows=query.executeQuery()){assertTrue(rows.next());assertEquals("NO",rows.getString(1));}
            }
        }
    }
    @Test void missingStorageMetadataIsAnExplicitBlock()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            var report=new OracleSegmentReadiness().inspect(new OracleSession(fixture.connection()),List.of(fixture.table("_MISSING")));
            assertFalse(report.valid());assertEquals("TARGET_STORAGE_METADATA_MISSING",report.issues().getFirst().code());
        }
    }
}
