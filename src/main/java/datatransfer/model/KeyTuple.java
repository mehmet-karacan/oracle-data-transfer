package datatransfer.model;

import java.util.List;

/**
 * Birleşik kayıt anahtarının kolon sırasını ve tipli değerlerini taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record KeyTuple(List<String> columns, List<OracleValue> values) {
    public KeyTuple {
        if (columns == null || values == null || columns.isEmpty() || columns.size() != values.size()
                || columns.stream().anyMatch(c -> c == null || c.isBlank())
                || columns.stream().distinct().count() != columns.size()
                || values.stream().anyMatch(v -> v == null || v.value() == null)) {
            throw new IllegalArgumentException("Anahtar kolonları ve dolu değerleri bire bir eşleşmelidir.");
        }
        columns = List.copyOf(columns);
        values = List.copyOf(values);
    }
}

