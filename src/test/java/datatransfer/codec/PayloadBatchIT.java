package datatransfer.codec;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.selection.SelectionPlanner;
import java.lang.reflect.*;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static datatransfer.oracle.OracleTestFixture.column;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer payload okumasının kayıt başına sorgu açmadan birleşik anahtar seçimini koruduğunu sınar.
 * Gerçek Oracle'da seçim sonrası değişiklik yapar ve bütün grupların özgün SCN değerlerini okuduğunu doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class PayloadBatchIT {
    @Test void batchesSelectedCompositeKeysAndKeepsOriginalSnapshotAndLobValues()throws Exception {
        try(var fixture=new OracleTestFixture();var mutator=new OracleTestFixture()) {
            fixture.createTable("_PB","ID NUMBER,CODE CHAR(4),VALUE_NUM NUMBER NOT NULL,B BLOB,PRIMARY KEY(ID,CODE)");
            String table=fixture.qualified(fixture.table("_PB"));
            fixture.execute("INSERT INTO "+table+" SELECT LEVEL,'A',LEVEL*7,HEXTORAW('CAFE') FROM DUAL CONNECT BY LEVEL<=514");
            fixture.connection().commit();fixture.awaitFlashbackReady("_PB");
            var definition=fixture.profileTable("_PB",List.of("ID","CODE"),List.of(column("ID",OracleType.NUMBER,false,false),column("CODE",OracleType.CHAR,false,false),column("VALUE_NUM",OracleType.NUMBER,false,false),column("B",OracleType.BLOB,true,false)));
            var profile=new Profile(1,"batch-snapshot",List.of(definition),List.of(new RootSelection(definition.table(),List.of(
                new FilterPredicate("ID",FilterOperator.GE,List.of(new OracleValue(OracleType.NUMBER,"1"))),
                new FilterPredicate("ID",FilterOperator.LE,List.of(new OracleValue(OracleType.NUMBER,"513")))),List.of())),List.of(),TransferLimits.defaults());
            var queryCount=new AtomicInteger();
            var connection=(Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args)->{
                if(method.getName().equals("prepareStatement")&&args[0] instanceof String sql&&sql.contains(" AS OF SCN ")&&sql.contains("\"VALUE_NUM\""))queryCount.incrementAndGet();
                try{return method.invoke(fixture.connection(),args);}catch(InvocationTargetException failure){throw failure.getCause();}
            });
            var session=new OracleSession(connection);
            try(var selection=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))) {
                assertEquals(513,selection.rows().size());
                mutator.execute("UPDATE "+table+" SET VALUE_NUM=-1");mutator.execute("INSERT INTO "+table+" VALUES(0,'A',-1,HEXTORAW('FFFF'))");mutator.connection().commit();
                var ids=new BitSet(514);var lobs=new MemoryLobStore();
                var summary=new PayloadEncoder().encode(selection,lobs,(row,bytes)->{
                    int id=Integer.parseInt(row.values().get("ID").value());assertTrue(id>=1&&id<=513);assertFalse(ids.get(id));ids.set(id);
                    assertEquals(id*7,Integer.parseInt(row.values().get("VALUE_NUM").value()));assertEquals("A   ",row.values().get("CODE").value());
                    assertArrayEquals(new byte[]{(byte)0xca,(byte)0xfe},lobs.data.get(row.values().get("B").lob().id()));
                });
                assertEquals(513,summary.rowCount());assertEquals(513,summary.lobCount());assertEquals(513,ids.cardinality());
                assertTrue(queryCount.get()<=8,"513 kayıt için açılan payload sorgusu: "+queryCount.get());
            }
        }
    }
}
