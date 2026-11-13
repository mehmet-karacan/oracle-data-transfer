package datatransfer.oracle;

import datatransfer.model.*;
import java.sql.*;
import java.time.*;
import java.util.HexFormat;

/**
 * Seçim anahtarlarını ve ilişki değerlerini JDBC satırından tiplerini koruyarak okur.
 * LOB içeriği bu okuyucunun kapsamı dışındadır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleScalarReader {
    /** Bir skaler kolonu okur. NULL bilgisini OracleValue içinde korur. */
    public OracleValue read(ResultSet row,int position,OracleType type) throws SQLException {
        String value=switch(type) {
            case NUMBER -> { var number=row.getBigDecimal(position);yield number==null?null:number.toPlainString(); }
            case VARCHAR2,CHAR -> row.getString(position);
            case NVARCHAR2,NCHAR -> row.getNString(position);
            case RAW -> { var bytes=row.getBytes(position);yield bytes==null?null:HexFormat.of().formatHex(bytes); }
            case DATE,TIMESTAMP -> { var timestamp=row.getObject(position,LocalDateTime.class);yield timestamp==null?null:timestamp.toString(); }
            case TIMESTAMP_WITH_TIME_ZONE -> { var timestamp=row.getObject(position,OffsetDateTime.class);yield timestamp==null?null:timestamp.toString(); }
            default -> throw new IllegalArgumentException("LOB değeri seçim anahtarı olamaz.");
        };
        return new OracleValue(type,value);
    }
}
