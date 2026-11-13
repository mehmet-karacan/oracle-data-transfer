package datatransfer.codec;

import datatransfer.model.*;
import datatransfer.oracle.*;
import org.junit.jupiter.api.*;
import java.util.*;
import java.io.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * BLOB, CLOB ve NCLOB değerlerini gerçek Oracle'da geçici locator üzerinden geri yazar.
 * NULL ve boş LOB ayrımı ile bozuk içerik reddini doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OracleLobCodecIT {
    private OracleTestFixture fixture;
    private TableMetadata metadata;
    private final OracleValueCodec codec=new OracleValueCodec();
    private final MemoryLobStore store=new MemoryLobStore();
    @BeforeEach void setup()throws Exception {
        fixture=new OracleTestFixture();fixture.createTable("_LS","ID NUMBER PRIMARY KEY,B BLOB,C CLOB,N NCLOB");
        fixture.createTable("_LT","ID NUMBER PRIMARY KEY,B BLOB,C CLOB,N NCLOB");
        fixture.execute("INSERT INTO "+q("_LS")+" VALUES(1,HEXTORAW('00FF0102'),TO_CLOB('Çağrı 😀'),TO_NCLOB(N'ş😀'))");
        fixture.execute("INSERT INTO "+q("_LS")+" VALUES(2,EMPTY_BLOB(),EMPTY_CLOB(),TO_NCLOB(EMPTY_CLOB()))");
        fixture.execute("INSERT INTO "+q("_LS")+" (ID) VALUES(3)");fixture.connection().commit();
        metadata=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table("_LS")).orElseThrow();
    }
    @AfterEach void cleanup()throws Exception { if(fixture!=null)fixture.close(); }
    @Test void roundTripsLobsIncludingNullAndEmpty() throws Exception {
        for(int id=1;id<=3;id++) {
            var source=read("_LS",id);
            try(var insert=fixture.connection().prepareStatement("INSERT INTO "+q("_LT")+" VALUES(?,?,?,?)")) {
                insert.setInt(1,id);var binds=new ArrayList<BindValue>();
                try {
                    for(int i=0;i<3;i++) { var bind=codec.decode(source.get(i),metadata.columns().get(List.of("B","C","N").get(i)),fixture.connection(),store,1024);binds.add(bind);bind.bind(insert,i+2); }
                    assertEquals(1,insert.executeUpdate());
                } finally { for(var bind:binds)bind.close(); }
            }
            var target=read("_LT",id);
            for(int i=0;i<3;i++) {
                if(id==3){assertNull(source.get(i).lob());assertNull(target.get(i).lob());}
                else {
                    assertNotNull(target.get(i).lob());assertEquals(source.get(i).lob().sha256(),target.get(i).lob().sha256());
                    assertEquals(source.get(i).lob().byteLength(),target.get(i).lob().byteLength());
                    if(id==2)assertEquals(0,target.get(i).lob().byteLength());
                }
            }
        }
        fixture.connection().rollback();
    }
    @Test void rejectsChangedTruncatedAndInvalidUtf8LobsBeforeInsert() throws Exception {
        var source=read("_LS",1);var blob=source.getFirst();store.data.put(blob.lob().id(),new byte[]{99});
        assertThrows(IOException.class,()->codec.decode(blob,metadata.columns().get("B"),fixture.connection(),store,1024));
        store.data.put(blob.lob().id(),new byte[]{0,(byte)255,1,3});
        assertThrows(IOException.class,()->codec.decode(blob,metadata.columns().get("B"),fixture.connection(),store,1024));
        var national=source.get(2);var original=national.lob();
        var wrongCount=new EncodedValue(OracleType.NCLOB,null,null,new LobReference(original.id(),original.byteLength(),original.characterLength()+1,original.sha256()));
        assertThrows(IOException.class,()->codec.decode(wrongCount,metadata.columns().get("N"),fixture.connection(),store,1024));
        var clob=source.get(1);store.data.put(clob.lob().id(),new byte[]{(byte)0xff});
        assertThrows(IOException.class,()->codec.decode(clob,metadata.columns().get("C"),fixture.connection(),store,1024));
        assertThrows(IllegalArgumentException.class,()->codec.decode(source.get(2),metadata.columns().get("N"),fixture.connection(),store,1));
    }
    @Test void rejectsCharacterLossInsideJdbcTemporaryClobBeforeBinding()throws Exception {
        var reference=new LobCodec().encodeText(new StringReader("ş"),OracleType.CLOB,1024,store);
        var value=new EncodedValue(OracleType.CLOB,null,null,reference);
        var connection=(java.sql.Connection)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{java.sql.Connection.class},(proxy,method,args)->{
            try {
                Object actual=method.invoke(fixture.connection(),args);
                if(!method.getName().equals("createClob"))return actual;
                var clob=(java.sql.Clob)actual;
                return java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{java.sql.Clob.class},(p,m,a)->{
                    try {
                        Object result=m.invoke(clob,a);
                        if(!m.getName().equals("setCharacterStream"))return result;
                        return new FilterWriter((Writer)result) {
                            @Override public void write(char[] chars,int start,int length)throws IOException {
                                out.write(new String(chars,start,length).replace('ş','?'));
                            }
                        };
                    } catch(java.lang.reflect.InvocationTargetException error){throw error.getCause();}
                });
            } catch(java.lang.reflect.InvocationTargetException error){throw error.getCause();}
        });
        assertThrows(IOException.class,()->codec.decode(value,metadata.columns().get("C"),connection,store,1024));
    }
    private List<EncodedValue> read(String suffix,int id)throws Exception {
        var values=new ArrayList<EncodedValue>();
        try(var statement=fixture.connection().prepareStatement("SELECT B,C,N FROM "+q(suffix)+" WHERE ID=?")) {
            statement.setInt(1,id);
            try(var row=statement.executeQuery()){assertTrue(row.next());for(int i=0;i<3;i++)values.add(codec.encode(row,i+1,metadata.columns().get(List.of("B","C","N").get(i)),store,1024));}
        }
        return values;
    }
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
}
