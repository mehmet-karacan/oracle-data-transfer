package datatransfer.model;


/**
 * Oracle Data Transfer kolonunun dahil edilme, maskeleme ve hedefte üretilme seçimini taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ColumnRule(String name, OracleType type, boolean nullable, boolean included, boolean masked, boolean unique,OracleValue maskValue,
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT) boolean targetGenerated) {
    /** Önceki profillerin kolonlarını hedefte üretilen olarak işaretlemeden korur. */
    public ColumnRule(String name,OracleType type,boolean nullable,boolean included,boolean masked,boolean unique,OracleValue maskValue) {
        this(name,type,nullable,included,masked,unique,maskValue,false);
    }
    /** Önceki profil API'sinde masked=true seçimini NULL maskeleme olarak korur. */
    public ColumnRule(String name,OracleType type,boolean nullable,boolean included,boolean masked,boolean unique) {
        this(name,type,nullable,included,masked,unique,null,false);
    }
}
