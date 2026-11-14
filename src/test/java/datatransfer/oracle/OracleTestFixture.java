package datatransfer.oracle;

import datatransfer.model.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

/**
 * Oracle Data Transfer entegrasyon testleri için yalnız kendi oluşturduğu nesneleri yönetir.
 * Var olan iş nesnelerine yazmaz ve yerel bağlantı sırlarını çıktıya taşımaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleTestFixture implements AutoCloseable {
    private final Connection connection;
    private final Deque<String> drops = new ArrayDeque<>();
    public final String prefix = "ODT_TEST_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
    public final String owner;

    /** Yerel test hesabıyla bağlantı açar. Kimlik dosyası veya bağlantı yoksa testi durdurur. */
    public OracleTestFixture() throws Exception {
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(".local/credentials.env"), StandardCharsets.UTF_8)) { properties.load(reader); }
        if (!"ODT_TEST_".equals(properties.getProperty("ORACLE_TEST_OBJECT_PREFIX"))) throw new IllegalStateException("Test öneki geçersiz.");
        var credentials = new Properties();
        credentials.setProperty("user", properties.getProperty("ORACLE_USER"));
        credentials.setProperty("password", properties.getProperty("ORACLE_PASSWORD"));
        credentials.setProperty("oracle.net.CONNECT_TIMEOUT", "10000");
        credentials.setProperty("oracle.jdbc.ReadTimeout", "15000");
        try {
            connection = DriverManager.getConnection("jdbc:oracle:thin:@//" + properties.getProperty("ORACLE_HOST") + ":"
                + properties.getProperty("ORACLE_PORT") + "/" + properties.getProperty("ORACLE_SERVICE_NAME"), credentials);
            connection.setAutoCommit(false);
            owner = connection.getMetaData().getUserName();
        } catch (SQLException error) { throw new IllegalStateException("Test bağlantısı başarısız. Oracle kodu: " + error.getErrorCode()); }
        finally { properties.clear(); credentials.clear(); }
    }

    /** Fixture kapanana kadar geçerli bağlantıyı verir. */
    public Connection connection() { return connection; }
    /** Bu koşuma özgü öneki nesne son ekine ekler. */
    public TableId table(String suffix) { return new TableId(owner, prefix + suffix); }
    /** Test SQL'i için owner ve nesne adını ayrı ayrı tırnaklar. */
    public String qualified(TableId id) { return quote(id.owner()) + "." + quote(id.name()); }
    /** Test nesnesinin adını SQL tanımlayıcısı olarak sınırlar. */
    public static String quote(String name) { return "\"" + name.replace("\"", "\"\"") + "\""; }

    /** Tabloyu oluşturur. Temizleme kaydını yalnız başarılı DDL sonrasında ekler. */
    public void createTable(String suffix, String definition) throws SQLException {
        createTable(suffix,definition,null);
    }
    /** SERIALIZABLE yazım testinin boş hedefini segmentleri hazır olarak oluşturur. Yalnız test DDL'idir. */
    public void createTableWithImmediateSegments(String suffix,String definition)throws SQLException {
        createTable(suffix,definition,true);
    }
    /** Ertelenmiş segment engelini sunucu varsayılanından bağımsız sınamak için boş test tablosu oluşturur. */
    public void createTableWithDeferredSegments(String suffix,String definition)throws SQLException {
        createTable(suffix,definition,false);
    }
    private void createTable(String suffix,String definition,Boolean immediate)throws SQLException {
        TableId id = table(suffix);
        execute("CREATE TABLE " + qualified(id) + " (" + definition + ")"+(immediate==null?"":immediate?" SEGMENT CREATION IMMEDIATE":" SEGMENT CREATION DEFERRED"));
        drops.push("DROP TABLE " + qualified(id) + " PURGE");
    }
    /** Test sequence nesnesini oluşturur ve kendi temizleme listesine ekler. */
    public void createSequence(String suffix) throws SQLException {
        var id = table(suffix);
        execute("CREATE SEQUENCE " + qualified(id) + " START WITH 100 NOCACHE");
        drops.push("DROP SEQUENCE " + qualified(id));
    }
    /** İzole test tablosuna ait trigger'ı oluşturur ve temizleme listesine ekler. */
    public void createTrigger(String suffix, String body) throws SQLException {
        var id = table(suffix);
        execute("CREATE TRIGGER " + qualified(id) + " " + body);
        drops.push("DROP TRIGGER " + qualified(id));
    }
    /** Test unique indeksini oluşturur ve temizleme listesine ekler. */
    public void createIndex(String suffix, String body) throws SQLException {
        var id = table(suffix);
        execute("CREATE UNIQUE INDEX " + qualified(id) + " " + body);
        drops.push("DROP INDEX " + qualified(id));
    }
    /** Yalnız testin denetlediği fixture SQL'ini çalıştırır. Ürün akışında kullanılmaz. */
    public void execute(String sql) throws SQLException { try (var statement = connection.createStatement()) { statement.execute(sql); } }

    /**
     * Yeni fixture tablosunun DDL sonrası flashback görünürlüğünü en fazla 20 saniye bekler.
     * Ürün SCN'si henüz alınmamıştır. Yalnız ORA-01466 için hazırlık sorgusunu tekrarlar.
     */
    public void awaitFlashbackReady(String suffix) throws SQLException,InterruptedException {
        long deadline=System.nanoTime()+java.time.Duration.ofSeconds(20).toNanos();
        while(true) {
            long scn;
            try(var statement=connection.prepareStatement("SELECT DBMS_FLASHBACK.GET_SYSTEM_CHANGE_NUMBER FROM DUAL");var rows=statement.executeQuery()) {
                if(!rows.next())throw new SQLException("Fixture SCN bilgisi yok.");
                scn=rows.getLong(1);
            }
            try(var statement=connection.prepareStatement("SELECT COUNT(*) FROM "+qualified(table(suffix))+" AS OF SCN ?")) {
                statement.setLong(1,scn);statement.setQueryTimeout(5);
                try(var rows=statement.executeQuery()) { if(rows.next())return; }
            } catch(SQLException error) {
                if(error.getErrorCode()!=1466||System.nanoTime()>=deadline)
                    throw new SQLException("Fixture flashback hazırlığı başarısız. Oracle kodu: "+error.getErrorCode());
            }
            Thread.sleep(250);
        }
    }

    /** Aynı kaynak ve hedef adıyla anahtarı koruyan bir test tablo profili kurar. */
    public TableProfile profileTable(String suffix, List<String> keys, List<ColumnRule> columns) {
        return new TableProfile(table(suffix), table(suffix), new StableKey(KeyKind.PRIMARY_KEY, keys), columns, List.of(), new IdStrategy(IdStrategyType.PRESERVE, null));
    }
    /** İlk tablonun sayısal anahtarından başlangıç seçimi içeren test profilini kurar. */
    public Profile profile(List<TableProfile> tables, List<Relation> relations) {
        var root = tables.getFirst();
        String key = root.key().columns().getFirst();
        return new Profile(1, "metadata-test", tables,
            List.of(new RootSelection(root.table(), List.of(new FilterPredicate(key, FilterOperator.EQ, List.of(new OracleValue(OracleType.NUMBER, "1")))), List.of())),
            relations, null);
    }
    /** Maskelenmeyen ve aktarıma dahil bir test kolonu tanımlar. */
    public static ColumnRule column(String name, OracleType type, boolean nullable, boolean unique) {
        return new ColumnRule(name, type, nullable, true, false, unique);
    }
    /** Açık veriyi geri alır ve yalnız bu fixture'ın oluşturduğu nesneleri ters sırada kaldırır. */
    @Override public void close() throws SQLException {
        SQLException failure = null;
        try {
            connection.rollback();
            while (!drops.isEmpty()) {
                try { execute(drops.pop()); } catch (SQLException error) { if (failure == null) failure = new SQLException("Test nesnesi temizlenemedi. Oracle kodu: " + error.getErrorCode()); }
            }
        } finally { connection.close(); }
        if (failure != null) throw failure;
    }
}
