package datatransfer.codec;

import java.sql.*;
import datatransfer.model.OracleType;
import datatransfer.model.ColumnMetadata;

/**
 * Doğrulanmış payload değerini JDBC parametresine kayıpsız bağlama işlemini taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class BindValue implements AutoCloseable {
    private final OracleType type;
    private final ColumnMetadata target;
    private Object value;
    private boolean closed;
    BindValue(OracleType type,Object value) { this(type,value,null); }
    BindValue(OracleType type,Object value,ColumnMetadata target) { this.type=type;this.value=value;this.target=target; }
    /** Hazırlanmış ifadeye değeri bağlar. Metin için hedef karakter kümesini okur ve kayıplı dönüşümü reddeder. */
    public void bind(PreparedStatement statement,int position) throws SQLException {
        if(closed)throw new IllegalStateException("Bind değeri kapalı.");
        validateText(statement.getConnection());
        int jdbcType=switch(type) {
            case NUMBER -> Types.NUMERIC;
            case VARCHAR2 -> Types.VARCHAR;
            case NVARCHAR2 -> Types.NVARCHAR;
            case CHAR -> Types.CHAR;
            case NCHAR -> Types.NCHAR;
            case DATE,TIMESTAMP -> Types.TIMESTAMP;
            case TIMESTAMP_WITH_TIME_ZONE -> Types.TIMESTAMP_WITH_TIMEZONE;
            case RAW -> Types.VARBINARY;
            case BLOB -> Types.BLOB;
            case CLOB -> Types.CLOB;
            case NCLOB -> Types.NCLOB;
        };
        if(value==null){statement.setNull(position,jdbcType);return;}
        switch(type) {
            case NUMBER -> statement.setBigDecimal(position,(java.math.BigDecimal)value);
            case VARCHAR2,CHAR -> statement.setString(position,(String)value);
            case NVARCHAR2,NCHAR -> statement.setNString(position,(String)value);
            case RAW -> statement.setBytes(position,(byte[])value);
            case BLOB -> statement.setBlob(position,(Blob)value);
            case CLOB -> statement.setClob(position,(Clob)value);
            case NCLOB -> statement.setNClob(position,(NClob)value);
            default -> statement.setObject(position,value,jdbcType);
        }
    }
    void validateText(Connection connection)throws SQLException {
        if(value instanceof String text&&target!=null)OracleTextRules.read(connection).validate(text,target);
    }
    /** Bind değerinin kullanım ömrünü bitirir. */
    @Override public void close()throws SQLException {
        if(closed)return;
        try { if(value instanceof Blob blob)blob.free();else if(value instanceof Clob clob)clob.free(); }
        finally { closed=true;value=null; }
    }
}
