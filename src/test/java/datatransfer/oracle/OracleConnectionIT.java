package datatransfer.oracle;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer için izin verilen gerçek test bağlantısını ve yeni tablo yetkisini sınar.
 * Yalnız bu koşumda oluşturulan rastgele ODT_TEST_ tablosunu temizler ve sırları yazdırmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OracleConnectionIT {
    @Test void connectsCreatesOwnFixtureAndCleansIt() throws Exception {
        var secrets = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(".local/credentials.env"), StandardCharsets.UTF_8)) {
            secrets.load(reader);
        }
        var host = required(secrets, "ORACLE_HOST");
        var port = required(secrets, "ORACLE_PORT");
        var service = required(secrets, "ORACLE_SERVICE_NAME");
        assertTrue(host.matches("[A-Za-z0-9.-]+") && port.matches("[0-9]{1,5}") && service.matches("[A-Za-z0-9_.-]+"));
        assertEquals("ODT_TEST_", required(secrets, "ORACLE_TEST_OBJECT_PREFIX"));
        String table = "ODT_TEST_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        var connectionProperties = new Properties();
        connectionProperties.setProperty("user", required(secrets, "ORACLE_USER"));
        connectionProperties.setProperty("password", required(secrets, "ORACLE_PASSWORD"));
        connectionProperties.setProperty("oracle.net.CONNECT_TIMEOUT", "10000");
        connectionProperties.setProperty("oracle.jdbc.ReadTimeout", "15000");
        try (var connection = DriverManager.getConnection("jdbc:oracle:thin:@//" + host + ":" + port + "/" + service, connectionProperties)) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement(); var result = statement.executeQuery("SELECT SYS_CONTEXT('USERENV','SESSION_USER') FROM dual")) {
                assertTrue(result.next());
                assertEquals(required(secrets, "ORACLE_USER").toUpperCase(Locale.ROOT), result.getString(1));
            }
            boolean created = false;
            try {
                try (var statement = connection.createStatement()) {
                    statement.executeUpdate("CREATE TABLE " + table + " (ID NUMBER PRIMARY KEY, LABEL VARCHAR2(40))");
                    created = true;
                }
                try (var statement = connection.prepareStatement("INSERT INTO " + table + " (ID,LABEL) VALUES (?,?)")) {
                    statement.setInt(1, 1); statement.setString(2, "profil doğrulama");
                    assertEquals(1, statement.executeUpdate());
                }
                connection.rollback();
                try (var statement = connection.createStatement(); var result = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
                    assertTrue(result.next()); assertEquals(0, result.getInt(1));
                }
            } finally {
                connection.rollback();
                if (created) {
                    try (var statement = connection.createStatement()) { statement.executeUpdate("DROP TABLE " + table + " PURGE"); }
                }
            }
            try (var statement = connection.prepareStatement("SELECT COUNT(*) FROM user_tables WHERE table_name = ?")) {
                statement.setString(1, table);
                try (var result = statement.executeQuery()) { assertTrue(result.next()); assertEquals(0, result.getInt(1)); }
            }
            System.out.println("Oracle smoke: session, isolated fixture, rollback and cleanup verified. Database major version: " + connection.getMetaData().getDatabaseMajorVersion());
        } catch (SQLException exception) {
            fail("Oracle smoke failed. Error code: " + exception.getErrorCode() + ", SQL state: " + exception.getSQLState());
        } finally {
            connectionProperties.clear(); secrets.clear();
        }
    }

    private String required(Properties properties, String name) {
        String value = properties.getProperty(name);
        if (value == null || value.isBlank()) throw new IllegalStateException("Yerel test ayarı eksik: " + name);
        return value;
    }
}
