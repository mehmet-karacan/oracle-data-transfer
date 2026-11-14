package datatransfer.model;

import java.util.*;

/**
 * Oracle Data Transfer için sequence tüketmeden anahtar üretim sınırlarını ve çalışma kipini taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record SequenceMetadata(TableId sequence, java.math.BigDecimal minValue, java.math.BigDecimal maxValue,
    java.math.BigDecimal incrementBy, boolean cycle, boolean ordered, long cacheSize, boolean scalable, boolean sharded, boolean sessionScoped) {}
