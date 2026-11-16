package datatransfer.cli;

import datatransfer.oracle.OracleTestFixture;
import java.io.*;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer hacim kabulündeki LOB okuma sorununu paket ve ürün motorundan bağımsız yeniden üretir.
 * Yalnız kendi fixture tablosunda saklama türünü seçer. Ürün veya sunucu ayarını değiştirmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class VolumeLobIsolationIT {
    private static final int BYTES=1_048_576;

    @ParameterizedTest
    @CsvSource({"SECUREFILE,SERIALIZABLE","BASICFILE,SERIALIZABLE","SECUREFILE,READ COMMITTED"})
    void readsEveryByteOfItsOwnUpdateBeforeRollback(String storage,String isolation)throws Exception {
        try(var fixture=new OracleTestFixture();var writer=new OracleTestFixture()) {
            fixture.createTableWithImmediateSegments("_LI","ID NUMBER PRIMARY KEY,B BLOB");
            String table=fixture.qualified(fixture.table("_LI"));
            if(storage.equals("BASICFILE"))fixture.execute("ALTER TABLE "+table+" MOVE LOB(B) STORE AS BASICFILE (PCTVERSION 10)");
            try(var query=fixture.connection().prepareStatement("SELECT SECUREFILE FROM USER_LOBS WHERE TABLE_NAME=? AND COLUMN_NAME='B'")) {
                query.setString(1,fixture.table("_LI").name());try(var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(storage.equals("SECUREFILE")?"YES":"NO",rows.getString(1));assertFalse(rows.next());}
            }
            try(var insert=fixture.connection().prepareStatement("INSERT INTO "+table+" VALUES(1,?)")) {
                insert.setBytes(1,new byte[BYTES]);assertEquals(1,insert.executeUpdate());
            }
            fixture.connection().commit();fixture.awaitFlashbackReady("_LI");var connection=writer.connection();
            try {
                try(var statement=connection.createStatement()){statement.execute("SET TRANSACTION ISOLATION LEVEL "+isolation);}
                assertBlob(connection,table,0);
                var blob=connection.createBlob();try {
                    byte[] data=new byte[8192];Arrays.fill(data,(byte)1);
                    try(var output=blob.setBinaryStream(1)){for(int index=0;index<BYTES/data.length;index++)output.write(data);}
                    try(var update=connection.prepareStatement("UPDATE "+table+" SET B=? WHERE ID=1")){update.setBlob(1,blob);assertEquals(1,update.executeUpdate());}
                    assertBlob(connection,table,1);
                }finally{blob.free();}
            }catch(IOException failure) {
                Integer code=null;for(Throwable cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql){code=sql.getErrorCode();break;}
                fail("LOB yeniden okuması başarısız. Storage="+storage+", isolation="+isolation+", Oracle code="+code);
            }finally {
                connection.rollback();assertBlob(fixture.connection(),table,0);
            }
        }
    }
    private void assertBlob(Connection connection,String table,int expected)throws Exception {
        try(var statement=connection.createStatement();var rows=statement.executeQuery("SELECT B FROM "+table+" WHERE ID=1")) {
            assertTrue(rows.next());var blob=rows.getBlob(1);long count=0;
            try(var input=blob.getBinaryStream()) {
                byte[] buffer=new byte[8192];int read;
                while((read=input.read(buffer))!=-1){for(int index=0;index<read;index++)assertEquals(expected,buffer[index]);count+=read;}
            }finally{blob.free();}
            assertEquals(BYTES,count);assertFalse(rows.next());
        }
    }
}
