package datatransfer.codec;

import datatransfer.selection.SelectionResult;
import java.io.*;
import java.sql.SQLException;
import datatransfer.model.*;
import datatransfer.oracle.SelectionReadException;
import java.util.*;

/**
 * Tamamlanan seçimi aynı SCN ile okuyup maskeleme, NDJSON ve LOB bütçesini uygular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class PayloadEncoder {
    /** Bütün kayıtlar ve son metadata kontrolü başarılıysa toplamları döndürür. Hata kısmi çıktıyı geçersiz kılar. */
    public PayloadSummary encode(SelectionResult selection,LobSink lobs,RowSink rows)throws SQLException,IOException {
        Objects.requireNonNull(lobs);Objects.requireNonNull(rows);
        var profile=selection.profile();var limits=profile.limits();
        var budget=new Budget(limits.maxUncompressedBytes());var countedLobs=counted(lobs,budget);
        var codec=new OracleValueCodec();var json=new RowJsonCodec();
        var textRules=new OracleTextRules[1];
        var definitions=new HashMap<TableId,TableProfile>();profile.tables().forEach(table->definitions.put(table.table(),table));
        try {
            for(var id:selection.rows().keySet()) {
                var definition=definitions.get(id.table());
                var columns=definition.columns().stream().filter(ColumnRule::included).toList();
                var metadata=selection.metadata().tables().get(id.table());
                selection.readRow(id,columns.stream().map(ColumnRule::name).toList(),result->{
                    try {
                        var values=new LinkedHashMap<String,EncodedValue>();
                        for(int i=0;i<columns.size();i++) {
                            var column=columns.get(i);var actual=metadata.columns().get(column.name());
                            if(column.masked()&&column.maskValue()!=null&&column.maskValue().value()!=null
                                &&Set.of(OracleType.CHAR,OracleType.NCHAR,OracleType.VARCHAR2,OracleType.NVARCHAR2).contains(column.type())&&textRules[0]==null)
                                textRules[0]=OracleTextRules.read(result.getStatement().getConnection());
                            var value=column.masked()?masked(column,actual,codec,textRules[0]):codec.encode(result,i+1,actual,countedLobs,limits.maxLobBytes());
                            values.put(column.name(),value);
                        }
                        var row=new RowEnvelope(1,id,values);byte[] bytes=json.encode(row,limits.maxRowBytes());budget.add(bytes.length);
                        rows.accept(row,bytes);budget.rows++;
                    } catch(IOException error){throw new SelectionReadException("Payload kodlama, boyut kontrolü veya çıktı yazımı başarısız. Kısmi çıktı kullanılamaz.",0);}
                });
            }
            selection.verifySourceMetadata();
            return new PayloadSummary(budget.rows,budget.lobs,budget.bytes);
        } catch(SQLException|RuntimeException|Error error){selection.close();throw error;}
    }
    private EncodedValue masked(ColumnRule rule,ColumnMetadata column,OracleValueCodec codec,OracleTextRules textRules)throws SQLException {
        String value=rule.maskValue()==null?null:rule.maskValue().value();
        if(value!=null&&Set.of(OracleType.CHAR,OracleType.NCHAR,OracleType.VARCHAR2,OracleType.NVARCHAR2).contains(rule.type()))value=textRules.pad(value,column);
        var masked=new EncodedValue(rule.type(),value,null);
        try(var validation=codec.decode(masked,column)){return masked;}
    }
    private LobSink counted(LobSink delegate,Budget budget) {
        return type->{
            var write=delegate.begin(type);
            return new LobWrite(){
                public OutputStream output()throws IOException {
                    var output=write.output();
                    return new FilterOutputStream(output){
                        @Override public void write(int value)throws IOException{budget.add(1);out.write(value);}
                        @Override public void write(byte[] bytes,int offset,int count)throws IOException{budget.add(count);out.write(bytes,offset,count);}
                    };
                }
                public String finish()throws IOException{String id=write.finish();budget.lobs++;return id;}
                public void close()throws IOException{write.close();}
            };
        };
    }
    /**
     * NDJSON ve LOB yazımlarını aynı açılmış bayt bütçesinden düşer.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class Budget {
        private final long maximum;long bytes;long rows;long lobs;
        Budget(long maximum){this.maximum=maximum;}
        void add(long count)throws IOException{if(count<0||count>maximum-bytes)throw new IOException("Toplam payload sınırı aşıldı.");bytes+=count;}
    }
}
