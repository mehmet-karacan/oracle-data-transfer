package datatransfer.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Objects;

/**
 * Profildeki bir Oracle değerinin tipini ve kayıpsız metin gösterimini taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record OracleValue(OracleType type, String value) {
    public OracleValue {
        Objects.requireNonNull(type, "Oracle tipi gereklidir.");
        if (value != null) {
            value = switch (type) {
                case NUMBER -> normalizeNumber(value);
                case VARCHAR2, NVARCHAR2, CHAR, NCHAR -> value.isEmpty() ? null : value;
                case RAW -> normalizeRaw(value);
                case DATE -> {
                    var parsed = LocalDateTime.parse(value);
                    if (parsed.getNano() != 0) {
                        throw new IllegalArgumentException("DATE kesirli saniye içeremez.");
                    }
                    yield parsed.toString();
                }
                case TIMESTAMP -> LocalDateTime.parse(value).toString();
                case TIMESTAMP_WITH_TIME_ZONE -> OffsetDateTime.parse(value).toString();
                default -> throw new IllegalArgumentException("LOB filtre veya anahtar değeri olamaz.");
            };
        }
    }

    /** Oracle'ın yirmi taban yüz basamağına sığan değerleri yuvarlamadan normalleştirir. */
    private static String normalizeNumber(String value) {
        if (value.length() > 256) throw new IllegalArgumentException("Sayı gösterimi çok uzundur.");
        var number = new BigDecimal(value).stripTrailingZeros();
        long exponent = (long) number.precision() - number.scale() - 1;
        long baseHundredDigits = Math.floorDiv(exponent, 2) - Math.floorDiv(-(long) number.scale(), 2) + 1;
        if (baseHundredDigits > 20 || (number.signum() != 0 && (exponent < -130 || exponent > 125))) {
            throw new IllegalArgumentException("Değer Oracle NUMBER sınırlarını aşıyor.");
        }
        return number.signum() == 0 ? "0" : number.toPlainString();
    }

    private static String normalizeRaw(String value) {
        if (value.isEmpty()) return null;
        if (value.length() % 2 != 0 || !value.matches("[0-9a-fA-F]*")) {
            throw new IllegalArgumentException("RAW değeri çift uzunluklu hex olmalıdır.");
        }
        return value.toUpperCase(Locale.ROOT);
    }

    /** Saat dilimli değerleri özgün offset bilgisini değiştirmeden aynı UTC anına göre karşılaştırır. */
    @Override public boolean equals(Object other) {
        return this == other || other instanceof OracleValue that
                && type == that.type && Objects.equals(equalityValue(), that.equalityValue());
    }

    /** Eşit Oracle değerlerinin anahtar haritalarında aynı hash değerini kullanmasını sağlar. */
    @Override public int hashCode() { return Objects.hash(type, equalityValue()); }

    private Object equalityValue() {
        return type == OracleType.TIMESTAMP_WITH_TIME_ZONE && value != null
                ? OffsetDateTime.parse(value).toInstant() : value;
    }
}
