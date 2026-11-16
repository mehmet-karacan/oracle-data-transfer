package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.model.*;
import datatransfer.oracle.*;
import java.sql.SQLException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer bağımsız SQL görüntü kontrolünün Oracle içinde farkı reddettiğini sınar.
 * Gerçek fixture ve anonim blok kullanır. İstemci çalıştırma veya tam betik kabulü değildir.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class SqlImageGuardIT {
    @Test void checksActualScalarValuesAndRejectsNullTextRawAndMissingRowDifferences()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_IG","ID NUMBER PRIMARY KEY,N NUMBER,V VARCHAR2(2000 CHAR),C CHAR(8 CHAR),R RAW(20),T TIMESTAMP(9)");
            String table=fixture.qualified(fixture.table("_IG"));
            fixture.execute("INSERT INTO "+table+" VALUES(1,1.25,'Çağrı & ''😀','A',HEXTORAW('CAFE'),TIMESTAMP '2026-11-16 12:30:00.123456789')");fixture.connection().commit();
            var session=new OracleSession(fixture.connection());var metadata=new OracleMetadataReader().inspectTable(session,fixture.table("_IG")).orElseThrow();
            var target=new TargetRowId(fixture.table("_IG"),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,"1"))));
            var expected=new LinkedHashMap<String,EncodedValue>();
            expected.put("ID",value(OracleType.NUMBER,"1"));expected.put("N",value(OracleType.NUMBER,"1.25"));
            expected.put("V",value(OracleType.VARCHAR2,"Çağrı & '😀"));expected.put("C",value(OracleType.CHAR,"A"));
            expected.put("R",value(OracleType.RAW,"cafe"));expected.put("T",value(OracleType.TIMESTAMP,"2026-11-16T12:30:00.123456789"));
            var guard=new SqlImageGuard(metadata,OracleTextRules.read(fixture.connection()));
            fixture.execute("ALTER SESSION SET NLS_COMP=LINGUISTIC");fixture.execute("ALTER SESSION SET NLS_SORT=BINARY_CI");
            execute(fixture,guard.render(target,expected,true));
            for(String name:List.of("N","V","C","R","T")) {
                var different=new LinkedHashMap<>(expected);different.put(name,value(expected.get(name).type(),null));
                assertEquals(20985,assertThrows(SQLException.class,()->execute(fixture,guard.render(target,different,false))).getErrorCode());
            }
            var caseChange=new LinkedHashMap<>(expected);caseChange.put("V",value(OracleType.VARCHAR2,"ÇAĞRI & '😀"));
            assertEquals(20985,assertThrows(SQLException.class,()->execute(fixture,guard.render(target,caseChange,false))).getErrorCode());
            for(var entry:Map.of("N",value(OracleType.NUMBER,"1.26"),"R",value(OracleType.RAW,"cafe00"),"T",value(OracleType.TIMESTAMP,"2026-11-16T12:30:00.123456788")).entrySet()) {
                var different=new LinkedHashMap<>(expected);different.put(entry.getKey(),entry.getValue());
                assertEquals(20985,assertThrows(SQLException.class,()->execute(fixture,guard.render(target,different,false))).getErrorCode());
            }
            fixture.execute("UPDATE "+table+" SET N=NULL");expected.put("N",value(OracleType.NUMBER,null));execute(fixture,guard.render(target,expected,false));
            expected.put("N",value(OracleType.NUMBER,"1.25"));assertEquals(20985,assertThrows(SQLException.class,()->execute(fixture,guard.render(target,expected,false))).getErrorCode());
            fixture.execute("DELETE FROM "+table);assertThrows(SQLException.class,()->execute(fixture,guard.render(target,expected,false)));
            fixture.connection().rollback();
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT COUNT(*) FROM "+table)){assertTrue(rows.next());assertEquals(1,rows.getInt(1));}
        }
    }
    @Test void comparesNationalTextAcrossChunkBoundariesAndPreservesZonedTimestampIdentity()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_IN","ID NUMBER PRIMARY KEY,V NVARCHAR2(1000),C NCHAR(8),D DATE,Z TIMESTAMP(9) WITH TIME ZONE");
            String table=fixture.qualified(fixture.table("_IN"));String national="ğ".repeat(127)+"😀İ"+"ş".repeat(300);
            try(var insert=fixture.connection().prepareStatement("INSERT INTO "+table+" VALUES(1,?,N'İ',DATE '2026-11-16',TO_TIMESTAMP_TZ('2026-11-16 12:30:00.123456789 Europe/Istanbul','YYYY-MM-DD HH24:MI:SS.FF9 TZR'))")) {
                insert.setNString(1,national);assertEquals(1,insert.executeUpdate());
            }
            fixture.connection().commit();var session=new OracleSession(fixture.connection());
            var metadata=new OracleMetadataReader().inspectTable(session,fixture.table("_IN")).orElseThrow();
            var target=new TargetRowId(fixture.table("_IN"),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,"1"))));
            var expected=new LinkedHashMap<String,EncodedValue>();expected.put("ID",value(OracleType.NUMBER,"1"));
            expected.put("V",value(OracleType.NVARCHAR2,national));expected.put("C",value(OracleType.NCHAR,"İ"));
            expected.put("D",value(OracleType.DATE,"2026-11-16T00:00:00"));
            expected.put("Z",new EncodedValue(OracleType.TIMESTAMP_WITH_TIME_ZONE,"2026-11-16T12:30:00.123456789+03:00","Europe/Istanbul"));
            var guard=new SqlImageGuard(metadata,OracleTextRules.read(fixture.connection()));execute(fixture,guard.render(target,expected,false));
            var changed=new LinkedHashMap<>(expected);changed.put("V",value(OracleType.NVARCHAR2,national.substring(0,national.length()-1)+"Ş"));
            assertEquals(20985,assertThrows(SQLException.class,()->execute(fixture,guard.render(target,changed,false))).getErrorCode());
            changed.put("V",expected.get("V"));changed.put("Z",value(OracleType.TIMESTAMP_WITH_TIME_ZONE,"2026-11-16T12:30:00.123456789+03:00"));
            assertEquals(20985,assertThrows(SQLException.class,()->execute(fixture,guard.render(target,changed,false))).getErrorCode());
            fixture.connection().rollback();
        }
    }
    private static EncodedValue value(OracleType type,String text){return new EncodedValue(type,text,null);}
    private static void execute(OracleTestFixture fixture,String script)throws SQLException {
        assertTrue(script.endsWith("/\n"));fixture.execute(script.substring(0,script.length()-2));
    }
}
