package datatransfer.model;

/**
 * Seçilen parent tabloya gelen FK ilişkisini çocuk tablosu ve sıralı kolonlarıyla tanımlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ForeignKeyMetadata(TableId childTable,String constraintName,java.util.List<String> childColumns,TableId parentTable,
    java.util.List<String> parentColumns,boolean enabled,boolean validated,boolean deferrable,String deleteRule) {
    public ForeignKeyMetadata { childColumns=java.util.List.copyOf(childColumns); parentColumns=java.util.List.copyOf(parentColumns); }
}
