package datatransfer.oracle;

import datatransfer.model.*;
import org.junit.jupiter.api.*;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer hedefinin profil dışındaki çocuk FK ilişkilerini ve kısmi sözlük görünürlüğünü gerçek Oracle üzerinde sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OracleReferenceReaderIT {
    private OracleTestFixture fixture;
    @BeforeAll void setup()throws Exception {
        fixture=new OracleTestFixture();fixture.createTable("_RP","ID NUMBER PRIMARY KEY,CODE VARCHAR2(20) UNIQUE,ALT VARCHAR2(20) UNIQUE");
        fixture.createTable("_RC","ID NUMBER PRIMARY KEY,PARENT_CODE VARCHAR2(20),FOREIGN KEY(PARENT_CODE) REFERENCES "+fixture.qualified(fixture.table("_RP"))+"(CODE)");
    }
    @AfterAll void cleanup()throws Exception{if(fixture!=null)fixture.close();}
    @Test void discoversIncomingUniqueReferencesOutsideTheTransferProfile()throws Exception {
        var session=new OracleSession(fixture.connection());var catalog=new OracleReferenceReader().inspect(session,Set.of(fixture.table("_RP")));
        var incoming=catalog.incoming().get(fixture.table("_RP"));
        assertEquals(1,incoming.size());assertEquals(fixture.table("_RC"),incoming.getFirst().childTable());
        assertEquals(List.of("PARENT_CODE"),incoming.getFirst().childColumns());assertEquals(List.of("CODE"),incoming.getFirst().parentColumns());
        var table=new OracleMetadataReader().inspectTable(session,fixture.table("_RP")).orElseThrow();assertTrue(catalog.protectedUniqueKeys(table).contains(List.of("CODE")));
        System.out.println("Reference catalog global visibility: "+catalog.complete());
    }
    @Test void lackOfGlobalDictionaryAccessNeverProvesAUniqueKeyUnreferenced()throws Exception {
        var connection=(Connection)java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args)->{
            if(method.getName().equals("prepareStatement")&&((String)args[0]).contains("DBA_"))throw new SQLException("Test dictionary permission boundary","42000",1031);
            try{return method.invoke(fixture.connection(),args);}catch(java.lang.reflect.InvocationTargetException e){throw e.getCause();}
        });
        var catalog=new OracleReferenceReader().inspect(new OracleSession(connection),Set.of(fixture.table("_RP")));assertFalse(catalog.complete());
        var table=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table("_RP")).orElseThrow();
        assertTrue(catalog.protectedUniqueKeys(table).containsAll(Set.of(List.of("CODE"),List.of("ALT"))));
        assertEquals(1,catalog.incoming().get(fixture.table("_RP")).size());
    }
}
