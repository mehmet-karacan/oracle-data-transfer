package datatransfer.oracle;

/**
 * Oracle Data Transfer seçim okumasını veri içeriği göstermeden durduran hatayı taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class SelectionReadException extends java.sql.SQLException {
    private static final long serialVersionUID=1L;
    /** Sadece güvenli hata açıklaması ve Oracle koduyla seçim hatası oluşturur. */
    public SelectionReadException(String message,int oracleCode) { super(message,null,oracleCode); }
}
