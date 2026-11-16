package datatransfer.sqlclient;

import datatransfer.codec.OracleTextRules;
import datatransfer.conflict.TargetRowId;
import datatransfer.model.*;
import datatransfer.oracle.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer son görüntü özetini gerçek SQLPlus ve SQLcl bind değişkenlerinde sınar.
 * Skaler farkları, NLS değişimini ve sonraki trigger'ın önceki kaydı değiştirmesini denetler.
 * Fixture nesneleri dışında veri değiştirmez. Son kabul veya iş LOB aktarımı testi değildir.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class SqlClientPostimageGuardIT {
    @TempDir Path directory;
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void preservesEveryScalarAndRejectsLaterTriggerChangesWithoutCommitting(ClientExecutable.Kind kind)throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_PG","ID NUMBER PRIMARY KEY,N NUMBER,V NVARCHAR2(1000),C CHAR(8 CHAR),R RAW(2000),D DATE,T TIMESTAMP(9),Z TIMESTAMP(9) WITH TIME ZONE,A NVARCHAR2(200)");
            String table=fixture.qualified(fixture.table("_PG"));String unicode="ğ".repeat(127)+"😀İ&'"+"ş".repeat(300);
            byte[] raw=new byte[1300];for(int i=0;i<raw.length;i++)raw[i]=(byte)(i%251);
            try(var insert=fixture.connection().prepareStatement("INSERT INTO "+table+" VALUES(1,1.25,?,'X',?,DATE '2026-11-16',TIMESTAMP '2026-11-16 12:30:00.123456789',TO_TIMESTAMP_TZ('2026-11-16 12:30:00.123456789 Europe/Istanbul','YYYY-MM-DD HH24:MI:SS.FF9 TZR'),N'first')")) {
                insert.setNString(1,unicode);insert.setBytes(2,raw);assertEquals(1,insert.executeUpdate());
            }
            fixture.execute("INSERT INTO "+table+"(ID) VALUES(2)");fixture.connection().commit();
            fixture.createTrigger("_PG_TR","AFTER INSERT ON "+table+" BEGIN UPDATE "+table+" SET A=N'late' WHERE ID=1; END;");
            var metadata=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table("_PG")).orElseThrow();
            var guard=new SqlPostimageGuard(metadata,OracleTextRules.read(fixture.connection()));var names=List.of("ID","N","V","C","R","D","T","Z","A");
            var first=target(fixture.table("_PG"),"1");var second=target(fixture.table("_PG"),"2");String binding="ODT_PG_"+UUID.randomUUID().toString().replace("-","").substring(0,16);
            try(var channel=SqlClientTestSupport.open(kind,directory)) {
                exchange(channel,"SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;\n"+guard.initialize(binding));
                exchange(channel,expectDifference(guard.capture(first,names,binding,1)));
                exchange(channel,guard.capture(first,names,binding,0)+guard.capture(second,names,binding,1)+guard.requireCount(binding,2));
                exchange(channel,expectDifference(guard.capture(first,names,binding,0))+expectDifference(guard.requireCount(binding,3)));
                exchange(channel,guard.verify(first,names,binding,0)+guard.verify(second,names,binding,1));
                for(String setting:List.of("NLS_NUMERIC_CHARACTERS=',.'","NLS_COMP=LINGUISTIC","NLS_SORT=BINARY_CI","NLS_CALENDAR='Thai Buddha'","TIME_ZONE='-05:00'"))
                    assertDoesNotThrow(()->exchange(channel,"ALTER SESSION SET "+setting+";\n"+guard.verify(first,names,binding,0)+guard.verify(second,names,binding,1)),setting);
                exchange(channel,"ALTER SESSION SET NLS_CALENDAR=Gregorian;\n");
                var changes=List.of("N=1.26","V=V||N'Ş'","C='Y'","R=UTL_RAW.CONCAT(R,HEXTORAW('01'))","D=D+1/86400","T=T+INTERVAL '0.000000001' SECOND(1,9)","Z=Z+INTERVAL '0.000000001' SECOND(1,9)","Z=TO_TIMESTAMP_TZ('2026-11-16 12:30:00.123456789 +03:00','YYYY-MM-DD HH24:MI:SS.FF9 TZH:TZM')","A=N'FIRST'","N=NULL");
                for(String change:changes)assertDoesNotThrow(()->exchange(channel,"SAVEPOINT ODT_EXPECT;\nUPDATE "+table+" SET "+change+" WHERE ID=1;\n"+expectDifference(guard.verify(first,names,binding,0))+"ROLLBACK TO ODT_EXPECT;\n"),change);
                exchange(channel,"SAVEPOINT ODT_EXPECT;\nUPDATE "+table+" SET A=N'new' WHERE ID=2;\n"+expectDifference(guard.verify(second,names,binding,1))+"ROLLBACK TO ODT_EXPECT;\n"+guard.verify(first,names,binding,0));
                exchange(channel,"INSERT INTO "+table+"(ID) VALUES(3);\n");
                var failure=assertThrows(IOException.class,()->exchange(channel,guard.verify(first,names,binding,0)));assertTrue(failure.getMessage().contains("ORA-20990"));
            }
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT A FROM "+table+" WHERE ID=1")){assertTrue(rows.next());assertEquals("first",rows.getNString(1));assertFalse(rows.next());}
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT COUNT(*) FROM "+table)){assertTrue(rows.next());assertEquals(2,rows.getInt(1));}
            try(var channel=SqlClientTestSupport.open(kind,directory)){exchange(channel,guard.initialize(binding)+guard.capture(first,names,binding,0)+guard.verify(first,names,binding,0)+guard.release(binding));}
        }
    }
    private static TargetRowId target(TableId table,String id){return new TargetRowId(table,new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,id))));}
    private static void exchange(SqlClientConnection channel,String script)throws IOException {
        String marker="ODT_"+UUID.randomUUID().toString().replace("-","");channel.exchange(script+"SELECT '"+marker+"' FROM DUAL;\n",marker);
    }
    private static String expectDifference(String script) {
        assertTrue(script.endsWith("/\n"));
        return "BEGIN\n"+script.substring(0,script.length()-2)+"RAISE_APPLICATION_ERROR(-20991,'ODT_EXPECTED_DIFFERENCE');\nEXCEPTION WHEN OTHERS THEN IF SQLCODE<>-20990 THEN RAISE; END IF;\nEND;\n/\n";
    }
}
