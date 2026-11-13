package datatransfer.model;

/**
 * Kaynak kayıt kimliğini bağlantı takma adı ve JDBC sürümünden bağımsız olarak veritabanına bağlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record SourceDatabaseIdentity(String databaseUniqueName,String databaseName,String containerName) {
    /** Canlı oturumun veritabanı ve PDB kimliğini alır. */
    public static SourceDatabaseIdentity from(TargetIdentity identity) {
        return new SourceDatabaseIdentity(identity.dbUniqueName(),identity.dbName(),identity.containerName());
    }
}
