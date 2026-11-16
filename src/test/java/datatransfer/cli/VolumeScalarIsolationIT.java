package datatransfer.cli;

import datatransfer.oracle.OracleTestFixture;
import java.sql.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer sayısal hacim hatasını ürün motoru ve şifreli günlük olmadan gerçek Oracle'da araştırır.
 * Kendi fixture bloklarını hazırlama ile izolasyon etkisini ayırır ve her işlem sonunda rollback sonucunu okur.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class VolumeScalarIsolationIT {
    @ParameterizedTest
    @CsvSource({"false,SERIALIZABLE","true,SERIALIZABLE","false,READ COMMITTED"})
    void insertsAllRowsThenRollsBackWithoutLosingTheOriginalTarget(boolean initialized,String isolation)throws Exception {
        try(var fixture=new OracleTestFixture();var observer=new OracleTestFixture()) {
            fixture.createTableWithImmediateSegments("_SI","ID NUMBER PRIMARY KEY,VALUE_NUM NUMBER NOT NULL");
            String table=fixture.qualified(fixture.table("_SI"));
            if(initialized) {
                fixture.execute("INSERT INTO "+table+" SELECT LEVEL,LEVEL*7 FROM DUAL CONNECT BY LEVEL<=1000");fixture.connection().commit();
                fixture.execute("DELETE FROM "+table);fixture.connection().commit();
            }
            fixture.execute("INSERT INTO "+table+" VALUES(0,-1)");fixture.connection().commit();
            int inserted=0;
            try {
                fixture.execute("SET TRANSACTION ISOLATION LEVEL "+isolation);
                try(var query=fixture.connection().prepareStatement("INSERT INTO "+table+" VALUES(?,?)")) {
                    query.setQueryTimeout(30);
                    for(int id=1;id<=1000;id++){query.setInt(1,id);query.setInt(2,id*7);assertEquals(1,query.executeUpdate());inserted++;}
                }
                try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT ID,VALUE_NUM FROM "+table+" ORDER BY ID")) {
                    for(int id=0;id<=1000;id++){assertTrue(rows.next());assertEquals(id,rows.getInt(1));assertEquals(id==0?-1:id*7,rows.getInt(2));}
                    assertFalse(rows.next());
                }
            }catch(SQLException failure) {
                fail("Sayısal yazım başarısız. Initialized="+initialized+", isolation="+isolation+", inserted="+inserted+", Oracle code="+failure.getErrorCode());
            }finally {
                fixture.connection().rollback();
                try(var query=observer.connection().createStatement();var rows=query.executeQuery("SELECT ID,VALUE_NUM FROM "+table)) {
                    assertTrue(rows.next());assertEquals(0,rows.getInt(1));assertEquals(-1,rows.getInt(2));assertFalse(rows.next());
                }
            }
        }
    }
}
