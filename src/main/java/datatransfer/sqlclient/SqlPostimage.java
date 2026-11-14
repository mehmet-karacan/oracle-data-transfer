package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.mapping.TargetRow;
import datatransfer.model.*;
import datatransfer.recovery.RecoveryImage;
import java.io.IOException;
import java.util.*;

/**
 * Oracle Data Transfer doğrulanmış SQL sonucunu tipli özetlerle saklar ve commit öncesinde yeniden karşılaştırır.
 * İlk yazımda üretilen audit alanları da bu karşılaştırmada sabittir. Tam satır içeriğini bellekte tutmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class SqlPostimage {
    private final RecoveryImage expected;
    private final TableMetadata metadata;
    private final List<ColumnMetadata> columns;
    private final OracleTextRules text;
    private final String marker;
    private final int maxBytes;
    SqlPostimage(TargetRow actual,TableMetadata metadata,List<ColumnMetadata> columns,OracleTextRules text,String marker,int maxBytes)throws IOException {
        expected=RecoveryImage.from(new TargetRowId(actual.table(),actual.key()),actual.values());
        this.metadata=metadata;this.columns=List.copyOf(columns);this.text=text;this.marker=marker;this.maxBytes=maxBytes;
    }
    String marker(){return marker;}
    String sql(){return new SqlRowReader(metadata,text).render(expected.target(),columns.stream().map(ColumnMetadata::name).toList(),false,marker);}
    SqlRowImage newImage(){return new SqlRowImage(marker,columns,maxBytes);}
    void verify(Map<String,EncodedValue> actual)throws IOException {
        if(!expected.matches(actual))throw new IllegalArgumentException("Son SQL doğrulamasında hedef değerleri değişti.");
    }
    @Override public String toString(){return "SqlPostimage[columnCount="+columns.size()+"]";}
}
