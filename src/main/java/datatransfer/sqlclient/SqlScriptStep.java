package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.conflict.*;
import datatransfer.mapping.TargetRow;
import datatransfer.model.*;
import datatransfer.oracle.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Oracle Data Transfer tek SQL işlem bloğunu beklenen hedef değerlerine ve satır protokolüne bağlar.
 * Gerçek audit değerlerini döndürür, izin verilmeyen kolon farkını reddeder. Commit yapmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class SqlScriptStep {
    private final TargetRow expected;private final TableMetadata metadata;private final List<ColumnMetadata> columns;
    private final Set<String> generated;private final OracleTextRules text;private final String sql,marker;private final int maxBytes;
    SqlScriptStep(TargetRow expected,TableMetadata metadata,List<ColumnMetadata> columns,Set<String> generated,OracleTextRules text,String sql,String marker,int maxBytes) {
        this.expected=expected;this.metadata=metadata;this.columns=List.copyOf(columns);this.generated=Set.copyOf(generated);this.text=text;this.sql=sql;this.marker=marker;this.maxBytes=maxBytes;
        if(sql.getBytes(StandardCharsets.UTF_8).length>1024*1024||sql.lines().anyMatch(line->line.getBytes(StandardCharsets.UTF_8).length>2000))throw new IllegalArgumentException("SQL işlem bloğu boyut sınırını aşıyor.");
        var names=new HashSet<>(columns.stream().map(ColumnMetadata::name).toList());
        var known=new HashSet<>(expected.values().keySet());known.addAll(expected.pendingColumns());
        if(!names.equals(known)||!names.containsAll(generated)||expected.key()==null)throw new IllegalArgumentException("SQL işleminin hedef görüntüsü eksik.");
    }
    String sql(){return sql;}
    String marker(){return marker;}
    SqlRowImage newImage(){return new SqlRowImage(marker,columns,maxBytes);}
    SqlPostimage checkpoint(Map<String,EncodedValue> actual)throws java.io.IOException {
        var row=verify(actual);return new SqlPostimage(row,metadata,columns,text,marker+"_FINAL",maxBytes);
    }
    TargetRow verify(Map<String,EncodedValue> actual) {
        if(!actual.keySet().equals(new HashSet<>(columns.stream().map(ColumnMetadata::name).toList())))throw new IllegalArgumentException("SQL son görüntüsünün kolonları değişti.");
        var target=new TargetRowId(expected.table(),expected.key());
        for(var column:columns) {
            var found=actual.get(column.name());
            if(found==null)throw new IllegalArgumentException("SQL son görüntüsünde kolon eksik.");
            try(var ignored=new OracleValueCodec().decode(found,column)){}catch(java.sql.SQLException failure){throw new IllegalArgumentException("SQL son görüntüsü çözülemedi.");}
            if(generated.contains(column.name()))continue;
            var value=expected.values().get(column.name());
            if(value==null)throw new IllegalArgumentException("SQL beklenen kolon değeri eksik.");
            if(OracleKeyComparison.isText(value.type()))value=new EncodedValue(value.type(),text.pad(value.value(),metadata.columns().get(column.name())),value.zoneId());
            if(ColumnDiff.between(target,column.name(),value,found).isPresent())throw new IllegalArgumentException("SQL hedef görüntüsü beklenen değerle uyuşmuyor.");
        }
        var keys=expected.key().columns();var key=new KeyTuple(keys,keys.stream().map(name->{var value=actual.get(name);return new OracleValue(value.type(),value.value());}).toList());
        var references=new LinkedHashMap<String,EncodedValue>();expected.referenceValues().keySet().forEach(name->references.put(name,actual.get(name)));
        return new TargetRow(expected.source(),expected.table(),expected.action(),actual,expected.writeColumns(),Set.of(),key,references);
    }
    @Override public String toString(){return "SqlScriptStep[action="+expected.action()+", columnCount="+columns.size()+"]";}
}
