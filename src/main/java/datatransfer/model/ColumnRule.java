package datatransfer.model;


/**
 * Aktarım profilindeki kolonun dahil edilme, maskeleme ve kimlik özelliklerini taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ColumnRule(String name, OracleType type, boolean nullable, boolean included, boolean masked, boolean unique,OracleValue maskValue) {
    /** Önceki profil API'sinde masked=true seçimini NULL maskeleme olarak korur. */
    public ColumnRule(String name,OracleType type,boolean nullable,boolean included,boolean masked,boolean unique) {
        this(name,type,nullable,included,masked,unique,null);
    }
}
