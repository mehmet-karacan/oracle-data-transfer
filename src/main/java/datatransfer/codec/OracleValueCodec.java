package datatransfer.codec;

import datatransfer.model.*;
import java.sql.*;
import datatransfer.oracle.*;
import java.time.*;
import java.math.*;
import java.util.*;

/**
 * Oracle Data Transfer skaler değerlerini payload gösterimine ve doğrulanmış hedef bind değerine çevirir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleValueCodec {
    private final OracleCapabilities capabilities=new OracleCapabilities();
    /** LOB için akış deposu kullanır. Skaler değerlerde aynı tipli kodlamayı uygular. */
    public EncodedValue encode(ResultSet row,int position,ColumnMetadata source,LobSink sink,long maxLobBytes) throws SQLException,java.io.IOException {
        var type=capabilities.supportedType(source).orElseThrow(()->new IllegalArgumentException("Kolon tipi desteklenmiyor."));
        var codec=new LobCodec();
        if(type==OracleType.BLOB) {
            var blob=row.getBlob(position);if(blob==null)return new EncodedValue(type,null,null);
            try(var input=blob.getBinaryStream()){return new EncodedValue(type,null,null,codec.encodeBinary(input,maxLobBytes,sink));}
            finally{blob.free();}
        }
        if(type==OracleType.CLOB||type==OracleType.NCLOB) {
            var clob=type==OracleType.NCLOB?row.getNClob(position):row.getClob(position);
            if(clob==null)return new EncodedValue(type,null,null);
            try(var input=clob.getCharacterStream()){return new EncodedValue(type,null,null,codec.encodeText(input,type,maxLobBytes,sink));}
            finally{clob.free();}
        }
        return encode(row,position,source);
    }
    /** LOB referansını doğrulayıp aynı bağlantıda geçici locator üretir. */
    public BindValue decode(EncodedValue value,ColumnMetadata target,Connection connection,LobSource source,long maxLobBytes) throws SQLException,java.io.IOException {
        if(capabilities.supportedType(target).orElse(null)!=value.type())throw new IllegalArgumentException("Payload ve hedef kolon tipi farklı.");
        if(value.lob()==null) {
            var bind=decode(value,target);bind.validateText(connection);return bind;
        }
        return new LobCodec().decode(value,connection,source,maxLobBytes);
    }
    /** JDBC satırının verilen kolonunu tipli payload değerine dönüştürür. */
    public EncodedValue encode(ResultSet row,int position,ColumnMetadata source) throws SQLException {
        var type=capabilities.supportedType(source).orElseThrow(()->new IllegalArgumentException("Kolon tipi desteklenmiyor."));
        if(type==OracleType.TIMESTAMP_WITH_TIME_ZONE) {
            var offset=row.getObject(position,OffsetDateTime.class);
            if(offset==null)return new EncodedValue(type,null,null);
            var zoned=row.getObject(position,ZonedDateTime.class);
            if(!zoned.toOffsetDateTime().equals(offset))throw new IllegalArgumentException("Oracle ve Java saat dilimi kuralları uyuşmuyor.");
            return new EncodedValue(type,offset.toString(),zoned.getZone() instanceof ZoneOffset?null:zoned.getZone().getId());
        }
        var value=new OracleScalarReader().read(row,position,type);
        return new EncodedValue(type,value.value(),null);
    }
    /** Hedef tipe ve hassasiyete uyan bind değerini üretir. Sessiz yuvarlama yapmaz. */
    public BindValue decode(EncodedValue value,ColumnMetadata target) {
        Objects.requireNonNull(value);
        if(value.lob()!=null)throw new IllegalArgumentException("LOB referansı için akış kaynağı gereklidir.");
        if(capabilities.supportedType(target).orElse(null)!=value.type())throw new IllegalArgumentException("Payload ve hedef kolon tipi farklı.");
        if(value.value()==null) {
            if(!target.nullable())throw new IllegalArgumentException("Hedef kolon NULL kabul etmiyor.");
            return new BindValue(value.type(),null);
        }
        try {
            Object decoded=switch(value.type()) {
                case NUMBER -> {
                    var number=new BigDecimal(value.value());
                    if(target.scale()!=null)number=number.setScale(target.scale(),RoundingMode.UNNECESSARY);
                    if(target.precision()!=null&&number.precision()>target.precision())throw new IllegalArgumentException("Sayı hedef precision sınırını aşıyor.");
                    yield number;
                }
                case VARCHAR2,NVARCHAR2,CHAR,NCHAR -> {
                    int length=value.type()==OracleType.NCHAR||value.type()==OracleType.NVARCHAR2?value.value().length():value.value().codePointCount(0,value.value().length());
                    if(length>target.charLength())throw new IllegalArgumentException("Metin hedef karakter sınırını aşıyor.");
                    yield value.value();
                }
                case RAW -> {
                    var bytes=HexFormat.of().parseHex(value.value());
                    if(bytes.length>target.dataLength())throw new IllegalArgumentException("RAW hedef uzunluğunu aşıyor.");
                    yield bytes;
                }
                case DATE,TIMESTAMP -> {
                    var timestamp=LocalDateTime.parse(value.value());
                    requireFraction(timestamp.getNano(),value.type()==OracleType.DATE?0:target.scale());
                    yield timestamp;
                }
                case TIMESTAMP_WITH_TIME_ZONE -> {
                    var offset=OffsetDateTime.parse(value.value());requireFraction(offset.getNano(),target.scale());
                    yield value.zoneId()==null?offset:ZonedDateTime.ofStrict(offset.toLocalDateTime(),offset.getOffset(),ZoneId.of(value.zoneId()));
                }
                default -> throw new IllegalArgumentException("LOB decode için akış sözleşmesi gereklidir.");
            };
            return new BindValue(value.type(),decoded,target);
        } catch(ArithmeticException|DateTimeException error) { throw new IllegalArgumentException("Değer hedef hassasiyetine veya saat dilimi kurallarına uymuyor."); }
    }
    private void requireFraction(int nano,Integer scale) {
        int digits=scale==null?6:scale;
        if(digits<0||digits>9||nano%((int)Math.pow(10,9-digits))!=0)throw new IllegalArgumentException("Zaman değeri hedef kesir hassasiyetini aşıyor.");
    }
}
