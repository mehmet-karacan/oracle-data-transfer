package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.model.*;
import datatransfer.oracle.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer gerçek satır görüntüsünü SQLPlus ve SQLcl oturumundan okuyup JDBC sonucuyla karşılaştırır.
 * NULL, uzun ulusal metin, RAW, hassas sayı ve saat dilimi bölgesi aynı değerleri vermelidir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SqlClientImageIT {
    @TempDir Path directory;private OracleTestFixture fixture;private TableMetadata metadata;private SqlRowReader reader;
    @BeforeAll void setup()throws Exception {
        fixture=new OracleTestFixture();fixture.createTableWithImmediateSegments("_WI","ID NUMBER PRIMARY KEY,N NUMBER,V VARCHAR2(4000),NV NVARCHAR2(2000),D DATE,TS TIMESTAMP(9),TZ TIMESTAMP(9) WITH TIME ZONE,R RAW(2000),C CHAR(6 CHAR),NC NCHAR(6)");
        String table=fixture.qualified(fixture.table("_WI"));
        fixture.execute("INSERT INTO "+table+" VALUES(1,1234567890123456789012345678901234567891,'A''& /',N'Çağrı 😀',CAST(TIMESTAMP '2026-02-03 04:05:06' AS DATE),TIMESTAMP '2026-02-03 04:05:06.123456789',(TIMESTAMP '2026-10-25 02:30:00.123456789 +02:00' AT TIME ZONE 'Europe/Berlin'),HEXTORAW('00FF'),'ab',N'ş')");
        fixture.execute("INSERT INTO "+table+"(ID) VALUES(2)");
        try(var update=fixture.connection().prepareStatement("UPDATE "+table+" SET V=?,NV=?,R=? WHERE ID=1")) {
            update.setString(1,"x".repeat(3999)+"\n");update.setNString(2,"a".repeat(127)+"😀"+"ş".repeat(1871));update.setBytes(3,new byte[2000]);assertEquals(1,update.executeUpdate());
        }
        fixture.connection().commit();metadata=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table("_WI")).orElseThrow();reader=new SqlRowReader(metadata,OracleTextRules.read(fixture.connection()));
    }
    @AfterAll void close()throws Exception {if(fixture!=null)fixture.close();}
    @Test void bothClientsReturnLosslessLongScalarValuesAndNulls()throws Exception {
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            for(int id:List.of(1,2)) {
                var expected=jdbc(id);String marker="ODT_"+UUID.randomUUID().toString().replace("-","");
                var columns=new ArrayList<>(metadata.columns().values());var image=new SqlRowImage(marker,columns,1024*1024);
                channel.read(reader.render(target(id),columns.stream().map(ColumnMetadata::name).toList(),false,marker),marker,image);
                assertEquals(expected,image.values(),kind.toString());
            }
        }
    }
    @Test void missingRowNeverProducesACompletedImage()throws Exception {
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            String marker="ODT_"+UUID.randomUUID().toString().replace("-","");var image=new SqlRowImage(marker,List.of(metadata.columns().get("ID")),1024);
            assertThrows(java.io.IOException.class,()->channel.read(reader.render(target(404),List.of("ID"),false,marker),marker,image));
            assertThrows(IllegalStateException.class,image::values);
        }
    }
    @Test void preservesHistoricalYearSignAndFixedOffset()throws Exception {
        String table=fixture.qualified(fixture.table("_WI"));
        fixture.execute("INSERT INTO "+table+"(ID,D,TS,TZ) VALUES(3,DATE '-0044-03-15',TIMESTAMP '-0044-03-15 12:30:00.123456789',TIMESTAMP '2026-01-01 12:30:00.123456789 +05:30')");fixture.connection().commit();
        var expected=jdbc(3);
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            String marker="ODT_"+UUID.randomUUID().toString().replace("-","");var columns=new ArrayList<>(metadata.columns().values());
            var image=new SqlRowImage(marker,columns,1024*1024);channel.read(reader.render(target(3),columns.stream().map(ColumnMetadata::name).toList(),false,marker),marker,image);
            assertEquals(expected,image.values(),kind.toString());
        }
    }
    private TargetRowId target(int id){return new TargetRowId(fixture.table("_WI"),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,Integer.toString(id)))));}
    private Map<String,EncodedValue> jdbc(int id)throws Exception {
        var result=new LinkedHashMap<String,EncodedValue>();var columns=new ArrayList<>(metadata.columns().values());
        try(var query=fixture.connection().prepareStatement("SELECT "+String.join(",",columns.stream().map(c->OracleIdentifier.quote(c.name())).toList())+" FROM "+fixture.qualified(fixture.table("_WI"))+" WHERE ID=?")) {
            query.setInt(1,id);try(var row=query.executeQuery()){assertTrue(row.next());for(int i=0;i<columns.size();i++)result.put(columns.get(i).name(),new OracleValueCodec().encode(row,i+1,columns.get(i)));}
        }return result;
    }
}
