package datatransfer.oracle;

/**
 * Oracle bağlantısının yaşam süresini ve kapanırken geri alma davranışını yönetir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleSession implements AutoCloseable {
    private final java.sql.Connection connection;
    /** Bağlantının kapatma sorumluluğunu alır. Oturumu paylaşan kod ayrıca kapatmamalıdır. */
    public OracleSession(java.sql.Connection connection) { this.connection = java.util.Objects.requireNonNull(connection); }
    /** Aynı transaction içinde kullanılacak JDBC bağlantısını döndürür. */
    public java.sql.Connection connection() { return connection; }
    /** Commit edilmemiş işi geri alarak bağlantıyı kapatır. */
    @Override public void close() throws java.sql.SQLException {
        try { if (!connection.isClosed() && !connection.getAutoCommit()) connection.rollback(); }
        finally { connection.close(); }
    }
}
