package datatransfer.sqlclient;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.model.*;
import datatransfer.oracle.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer süreç kanalını gerçek SQLPlus ve SQLcl ile test veritabanında sınar.
 * Parolalar stdin üzerinden gider. Yalnız fixture tablosuna yazılır ve açık işlem kapanışta geri alınır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class SqlClientChannelIT {
    @TempDir Path directory;
    private static final Map<ClientExecutable.Kind,ClientExecutable> clients=new EnumMap<>(ClientExecutable.Kind.class);
    @BeforeAll static void inspectClients()throws Exception {
        var settings=new ObjectMapper().readTree(Files.readString(Path.of(".local/tools/clients.json")));
        for(var kind:ClientExecutable.Kind.values())clients.put(kind,ClientExecutable.inspect(Path.of(settings.get(kind==ClientExecutable.Kind.SQLPLUS?"sqlplus":"sqlcl").get("path").asText()),kind));
    }
    @Test void bothClientsKeepSessionOpenAndRollbackWithoutImplicitCommit()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTableWithImmediateSegments("_CH","ID NUMBER PRIMARY KEY,V NVARCHAR2(2000)");
            String table=fixture.qualified(fixture.table("_CH"));
            for(var kind:ClientExecutable.Kind.values())try(var channel=open(kind)) {
                String marker=marker();
                var column=new OracleMetadataReader().inspectTable(new OracleSession(fixture.connection()),fixture.table("_CH")).orElseThrow().columns().get("V");
                String text="İstanbul '&name\r\n/\nEXIT SUCCESS COMMIT\n😀";
                String value=new OracleSqlLiteral().render(new datatransfer.codec.EncodedValue(OracleType.NVARCHAR2,text,null),column);
                channel.exchange("SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;\nINSERT INTO "+table+" VALUES (1,"+value+");\nSELECT '"+marker+"' FROM "+table+" WHERE ID=1 AND V="+value+";\n",marker);
                try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+table);var rows=query.executeQuery()) {assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
                marker=marker();channel.exchange("ROLLBACK;\nSELECT '"+marker+"' FROM DUAL;\n",marker);
                try(var query=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+table);var rows=query.executeQuery()) {assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
            }
        }
    }
    @Test void bothClientsRejectSp2AndNeverTreatFollowingMarkerAsSuccess()throws Exception {
        for(var kind:ClientExecutable.Kind.values())try(var channel=open(kind)) {
            String marker=marker();
            var error=assertThrows(java.io.IOException.class,()->channel.exchange("ODT_INVALID_COMMAND private_value\nSELECT '"+marker+"' FROM DUAL;\n",marker),kind.toString());
            assertTrue(error.getMessage().contains("SP2-")||error.getMessage().contains("CLIENT_ERROR"),kind+": "+error.getMessage());
        }
    }
    @Test void bothClientsRejectOracleFailureWithoutLoggingStatementOrPayload()throws Exception {
        for(var kind:ClientExecutable.Kind.values())try(var channel=open(kind)) {
            String marker=marker();
            var error=assertThrows(java.io.IOException.class,()->channel.exchange("BEGIN RAISE_APPLICATION_ERROR(-20001,'private_value'); END;\n/\nSELECT '"+marker+"' FROM DUAL;\n",marker));
            assertFalse(error.getMessage().contains("private_value"));
            assertTrue(error.getMessage().contains("ORA-20001"),kind+": "+error.getMessage());
        }
    }
    @Test void neitherClientAcceptsEchoedMarkerWhenConnectionEnds()throws Exception {
        for(var kind:ClientExecutable.Kind.values())try(var channel=open(kind)) {
            String marker=marker();
            assertThrows(java.io.IOException.class,()->channel.exchange("prompt NOT_"+marker+"\nexit failure rollback\n",marker),kind.toString());
        }
    }
    @Test void closingEitherClientReleasesItsLockAndRollsBackActualUpdate()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTableWithImmediateSegments("_CL","ID NUMBER PRIMARY KEY,V VARCHAR2(20)");String table=fixture.qualified(fixture.table("_CL"));
            fixture.execute("INSERT INTO "+table+" VALUES(1,'before')");fixture.connection().commit();
            for(var kind:ClientExecutable.Kind.values()) {
                try(var channel=open(kind)) {
                    String marker=marker();channel.exchange("UPDATE "+table+" SET V='after' WHERE ID=1;\nSELECT '"+marker+"' FROM "+table+" WHERE V='after';\n",marker);
                    try(var query=fixture.connection().prepareStatement("SELECT V FROM "+table+" FOR UPDATE NOWAIT")) {
                        var error=assertThrows(java.sql.SQLException.class,query::executeQuery);assertEquals(54,error.getErrorCode());
                    }
                }
                long deadline=System.nanoTime()+Duration.ofSeconds(10).toNanos();
                while(true) {
                    try(var query=fixture.connection().prepareStatement("SELECT V FROM "+table+" FOR UPDATE NOWAIT");var rows=query.executeQuery()) {
                        assertTrue(rows.next());assertEquals("before",rows.getString(1));break;
                    }catch(java.sql.SQLException failure) {if(failure.getErrorCode()!=54||System.nanoTime()>=deadline)throw failure;Thread.sleep(100);}
                }
                fixture.connection().rollback();
            }
        }
    }
    private SqlClientChannel open(ClientExecutable.Kind kind)throws Exception {
        var client=clients.get(kind);
        var values=new Properties();try(var reader=Files.newBufferedReader(Path.of(".local/credentials.env"),StandardCharsets.UTF_8)){values.load(reader);}
        try {
            var profile=new ConnectionProfile(values.getProperty("ORACLE_HOST"),Integer.parseInt(values.getProperty("ORACLE_PORT")),values.getProperty("ORACLE_SERVICE_NAME"),values.getProperty("ORACLE_USER"),"test",OracleTransport.TCP);
            var parent=Files.createDirectories(directory.resolve("client work"));
            return SqlClientChannel.open(client,profile,reference->values.getProperty("ORACLE_PASSWORD").toCharArray(),parent,Duration.ofSeconds(30));
        } finally {values.clear();}
    }
    private String marker(){return "ODT_"+UUID.randomUUID().toString().replace("-","");}
}
