package datatransfer.codec;

import datatransfer.model.*;
import java.sql.*;
import oracle.sql.CharacterSet;

/**
 * Oracle Data Transfer metinlerinin hedef karakter kümesini, bayt sınırını ve sabit uzunluk dolgusunu doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleTextRules {
    private final CharacterSet databaseCharset;
    private final CharacterSet nationalCharset;
    /** Oracle karakter kümesi kimliklerini alır. */
    public OracleTextRules(int databaseCharset,int nationalCharset) {
        if(databaseCharset<=0||nationalCharset<=0)throw new IllegalArgumentException("Karakter kümesi kimliği geçersiz.");
        this.databaseCharset=CharacterSet.make(databaseCharset);this.nationalCharset=CharacterSet.make(nationalCharset);
    }
    /** Bağlantının veritabanı ve ulusal karakter kümesi kimliklerini salt okunur sorguyla alır. */
    public static OracleTextRules read(Connection connection)throws SQLException {
        int database=0,national=0;
        try(var statement=connection.prepareStatement("SELECT PARAMETER,NLS_CHARSET_ID(VALUE) FROM NLS_DATABASE_PARAMETERS WHERE PARAMETER IN ('NLS_CHARACTERSET','NLS_NCHAR_CHARACTERSET')")) {
            statement.setQueryTimeout(30);
            try(var rows=statement.executeQuery()) {
                while(rows.next()) {
                    if("NLS_CHARACTERSET".equals(rows.getString(1)))database=rows.getInt(2);
                    else if("NLS_NCHAR_CHARACTERSET".equals(rows.getString(1)))national=rows.getInt(2);
                }
            }
        } catch(SQLException error){throw new SQLException("Oracle karakter kümesi bilgisi okunamadı.",error.getSQLState(),error.getErrorCode());}
        if(database==0||national==0)throw new SQLException("Oracle karakter kümesi bilgisi eksik.");
        return new OracleTextRules(database,national);
    }
    /** Kaybolan karakter veya aşılmış uzunluk varsa değeri reddeder. */
    public void validate(String value,ColumnMetadata column) {
        if(value==null)return;
        var charset=charset(column);int bytes=encodedLength(value,charset);
        int characters=characterLength(value,charset);
        if(bytes>column.dataLength()||characters>column.charLength())throw new IllegalArgumentException("Metin hedef kolon uzunluğunu aşıyor.");
    }
    /** CHAR ve NCHAR maske değerini Oracle uzunluk birimiyle boşlukla tamamlar. */
    public String pad(String value,ColumnMetadata column) {
        validate(value,column);if(value==null)return null;
        if(!"CHAR".equals(column.dataType())&&!"NCHAR".equals(column.dataType()))return value;
        var charset=charset(column);
        int spaces="B".equals(column.charSemantics())?column.dataLength()-encodedLength(value,charset):column.charLength()-characterLength(value,charset);
        String padded=value+" ".repeat(spaces);validate(padded,column);return padded;
    }
    private CharacterSet charset(ColumnMetadata column) {
        return switch(column.dataType()) {
            case "NCHAR","NVARCHAR2" -> nationalCharset;
            case "CHAR","VARCHAR2" -> databaseCharset;
            default -> throw new IllegalArgumentException("Skaler metin kolonu gereklidir.");
        };
    }
    private int encodedLength(String value,CharacterSet charset) {
        try {
            byte[] encoded=charset.convert(value);
            if(!value.equals(charset.toString(encoded,0,encoded.length)))throw new IllegalArgumentException("Metin hedef karakter kümesinde kayıpsız gösterilemiyor.");
            return encoded.length;
        } catch(SQLException error){throw new IllegalArgumentException("Metin hedef karakter kümesinde kayıpsız gösterilemiyor.");}
    }
    private int characterLength(String value,CharacterSet charset) {
        return charset.getOracleId()==871||charset.getOracleId()==2000?value.length():value.codePointCount(0,value.length());
    }
}
