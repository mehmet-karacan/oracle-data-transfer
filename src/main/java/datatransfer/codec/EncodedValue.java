package datatransfer.codec;

import datatransfer.model.*;

/**
 * Oracle Data Transfer skaler payload değerini tip etiketi ve varsa saat dilimi bölgesiyle taşır.
 * NULL değerde value ve lob alanları birlikte null olur. Boş LOB ayrı bir referans taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record EncodedValue(OracleType type,String value,String zoneId,LobReference lob) {
    public EncodedValue {
        var normalized=new OracleValue(type,value);
        value=normalized.value();
        if(zoneId!=null&&(type!=OracleType.TIMESTAMP_WITH_TIME_ZONE||value==null||zoneId.isBlank()))
            throw new IllegalArgumentException("Saat dilimi bölgesi bu değerle uyumsuz.");
        if(value!=null&&value.codePoints().anyMatch(c->c>=0xD800&&c<=0xDFFF))
            throw new IllegalArgumentException("Değer geçersiz Unicode içeriyor.");
        if(lob!=null&&(value!=null||zoneId!=null||!(type==OracleType.BLOB||type==OracleType.CLOB||type==OracleType.NCLOB)
            ||(type==OracleType.BLOB?lob.characterLength()!=-1:lob.characterLength()<0)))throw new IllegalArgumentException("LOB referansı değer tipiyle uyumsuz.");
    }
    /** Skaler değer veya tipli NULL oluşturur. */
    public EncodedValue(OracleType type,String value,String zoneId) { this(type,value,zoneId,null); }
}
