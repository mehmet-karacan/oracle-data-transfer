package datatransfer.sqlclient;

import datatransfer.model.TargetIdentity;
import datatransfer.oracle.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.file.Path;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer hedef kimliğini SQLPlus ve SQLcl oturumlarının gerçek USERENV değerleriyle sınar.
 * JDBC sürücüsü yerine bağlantının veritabanı, servis, kullanıcı ve schema kapsamı karşılaştırılır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SqlClientIdentityIT {
    @TempDir static Path directory;
    private OracleTestFixture fixture;
    private TargetIdentity identity;
    @BeforeAll void setup()throws Exception {fixture=new OracleTestFixture();identity=new OracleMetadataReader().identity(new OracleSession(fixture.connection()));}
    @AfterAll void cleanup()throws Exception {if(fixture!=null)fixture.close();}
    @Test void acceptsSameDatabaseScopeInBothNativeClients()throws Exception {
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            String marker=marker();channel.exchange(SqlTargetIdentity.render(identity,marker),marker);
        }
    }
    @ParameterizedTest @ValueSource(ints={0,1,2,3,4,5})
    void rejectsEveryChangedScopeField(int field)throws Exception {
        String[] values={identity.dbUniqueName(),identity.dbName(),identity.containerName(),identity.serviceName(),identity.sessionUser(),identity.currentSchema()};
        values[field]="ODT_WRONG_SCOPE";
        var wrong=new TargetIdentity(values[0],values[1],values[2],values[3],values[4],values[5],identity.databaseMajorVersion(),identity.databaseVersion(),identity.driverVersion());
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            String marker=marker();assertThrows(java.io.IOException.class,()->channel.exchange(SqlTargetIdentity.render(wrong,marker),marker));
        }
    }
    @Test void detectsSchemaChangedInsideTheNativeSession()throws Exception {
        assertNotEquals("SYS",identity.currentSchema());
        for(var kind:ClientExecutable.Kind.values())try(var channel=SqlClientTestSupport.open(kind,directory)) {
            String ready=marker();channel.exchange("ALTER SESSION SET CURRENT_SCHEMA=SYS;\nSELECT '"+ready+"' FROM DUAL;\n",ready);
            String checked=marker();assertThrows(java.io.IOException.class,()->channel.exchange(SqlTargetIdentity.render(identity,checked),checked));
        }
    }
    private String marker(){return "ODT_"+UUID.randomUUID().toString().replace("-","");}
}
