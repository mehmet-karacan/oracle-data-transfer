package datatransfer.model;

/**
 * Oracle Data Transfer kaydını kaynak veritabanı, tablo ve sıralı tipli anahtarıyla tanımlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record SourceRowId(SourceDatabaseIdentity source,TableId table,KeyTuple key) {}
