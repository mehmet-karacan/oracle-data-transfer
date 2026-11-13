package datatransfer.model;

import java.util.*;

/**
 * Sequence tüketmeden mevcut anahtar üretim sınırlarını taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record SequenceMetadata(TableId sequence, java.math.BigDecimal minValue, java.math.BigDecimal maxValue,
    java.math.BigDecimal incrementBy, boolean cycle, boolean ordered, long cacheSize) {}
