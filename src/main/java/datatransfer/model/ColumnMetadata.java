package datatransfer.model;

import java.util.*;

/**
 * Oracle kolonunun tip, varsayılan değer ve üretilen kolon özelliklerini kayıpsız taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ColumnMetadata(String name, String dataType, String typeOwner, int dataLength, Integer precision, Integer scale,
    int charLength, String charSemantics, boolean nullable, int ordinal, boolean virtualColumn, boolean invisible,
    boolean identity, String identityGeneration, String identitySequence, boolean defaultOnNull, String defaultExpression, String collation) {}
