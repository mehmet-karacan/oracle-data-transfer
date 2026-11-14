package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.model.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Oracle Data Transfer skaler değerlerini SQL istemcisinin komut satırına taşmadan Oracle ifadesine çevirir.
 * Metinleri kısa ASCII UNISTR parçalarıyla üretir. Kolon hassasiyeti ve skaler boyut aşımı reddedilir.
 * Veritabanı karakter kümesi uyumu ve satır son görüntüsü yürütücü tarafından ayrıca doğrulanır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleSqlLiteral {
    private static final DateTimeFormatter TIMESTAMP=DateTimeFormatter.ofPattern("-MM-dd HH:mm:ss.SSSSSSSSS",Locale.ROOT);
    private static final char[] HEX="0123456789ABCDEF".toCharArray();
    /** Doğrulanmış hedef kolona yazılacak tek skaler SQL ifadesini üretir. LOB kabul etmez. */
    public String render(EncodedValue value,ColumnMetadata column) {
        Objects.requireNonNull(value);Objects.requireNonNull(column);
        if(value.type()==OracleType.BLOB||value.type()==OracleType.CLOB||value.type()==OracleType.NCLOB)
            throw new IllegalArgumentException("SQL istemcisi LOB değerini desteklemiyor.");
        new OracleValueCodec().decode(value,column);
        String text=value.value();
        if(text==null)return "NULL";
        if(text.length()>(value.type()==OracleType.RAW?65534:32767))throw new IllegalArgumentException("SQL skaler değer sınırı aşıldı.");
        return switch(value.type()) {
            case NUMBER -> text;
            case VARCHAR2,CHAR -> unicode(text,false);
            case NVARCHAR2,NCHAR -> unicode(text,true);
            case RAW -> raw(text);
            case TIMESTAMP -> timestamp(LocalDateTime.parse(text));
            case DATE -> "CAST("+timestamp(LocalDateTime.parse(text))+" AS DATE)";
            case TIMESTAMP_WITH_TIME_ZONE -> zoned(value);
            default -> throw new IllegalArgumentException("SQL istemcisi tipi desteklemiyor.");
        };
    }
    private String unicode(String value,boolean national) {
        var parts=new ArrayList<String>();
        for(int start=0;start<value.length();) {
            int end=Math.min(value.length(),start+256);
            if(end<value.length()&&Character.isHighSurrogate(value.charAt(end-1)))end--;
            var part=new StringBuilder();
            if(!national)part.append("TO_CHAR(");
            part.append("UNISTR('");
            for(int index=start;index<end;index++) {
                char unit=value.charAt(index);part.append('\\');
                for(int shift=12;shift>=0;shift-=4)part.append(HEX[(unit>>shift)&15]);
            }
            part.append("')");if(!national)part.append(')');parts.add(part.toString());start=end;
        }
        return "("+String.join("\n||",parts)+")";
    }
    private String raw(String hex) {
        var parts=new ArrayList<String>();
        for(int start=0;start<hex.length();start+=512)parts.add("HEXTORAW('"+hex.substring(start,Math.min(hex.length(),start+512))+"')");
        while(parts.size()>1) {
            var next=new ArrayList<String>();
            for(int start=0;start<parts.size();start+=2)
                next.add(start+1==parts.size()?parts.get(start):"UTL_RAW.CONCAT(\n"+parts.get(start)+",\n"+parts.get(start+1)+"\n)");
            parts=next;
        }
        return parts.getFirst();
    }
    private String dateText(LocalDateTime value) {
        // Oracle'da yıl sıfırı yoktur. ISO yıl sıfırı Oracle MÖ 1, ISO -43 ise Oracle MÖ 44 olur.
        int year=value.getYear();if(year<=0)year--;
        if(year < -4712||year==0||year>9999)throw new IllegalArgumentException("Tarih Oracle yıl aralığı dışında.");
        return String.format(Locale.ROOT,year<0?"%05d":"%04d",year)+TIMESTAMP.format(value);
    }
    private String timestamp(LocalDateTime value){return "TIMESTAMP '"+dateText(value)+"'";}
    private String zoned(EncodedValue value) {
        var offset=OffsetDateTime.parse(value.value());
        if(offset.getOffset().getTotalSeconds()%60!=0)throw new IllegalArgumentException("Oracle saat dilimi dakika hassasiyetinde olmalıdır.");
        String zone=offset.getOffset().equals(ZoneOffset.UTC)?"+00:00":offset.getOffset().getId();
        String literal="TIMESTAMP '"+dateText(offset.toLocalDateTime())+" "+zone+"'";
        if(value.zoneId()==null)return literal;
        // ZoneId doğrulaması codec tarafından yapılır. İstemci sözdizimine yalnız güvenli bölge adı alınır.
        if(!value.zoneId().matches("[A-Za-z0-9_./+:-]{1,128}"))throw new IllegalArgumentException("SQL saat dilimi bölge adı desteklenmiyor.");
        return "("+literal+" AT TIME ZONE '"+value.zoneId()+"')";
    }
}
