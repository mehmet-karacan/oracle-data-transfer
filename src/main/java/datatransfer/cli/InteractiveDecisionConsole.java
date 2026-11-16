package datatransfer.cli;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import datatransfer.archive.VerifiedPackage;
import datatransfer.codec.EncodedValue;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.model.*;
import java.io.*;
import java.sql.SQLException;
import java.util.*;

/**
 * Oracle Data Transfer kayıtlarını sayfalayarak açık konsol kararlarını toplar ve değiştirir.
 * Tek kolon ayrıntısını ayrı istekle gösterir. Yalnız doğrulanmış planın tam özeti onaylanırsa sonuç döndürür.
 * Dosya veya veritabanı yazmaz. Paket ve önizleme çağıranın doğruladığı oturumda açık kalmalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class InteractiveDecisionConsole {
    private static final int PAGE_SIZE=20,MAX_LINE=4096,VALUE_PREVIEW=256;
    private final JsonMapper json=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(4).maxStringLength(MAX_LINE).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    /** Gerçek konsol yoksa etkileşimli giriş sağlamaz. Standart girdiye veya yönlendirilmiş dosyaya geçmez. */
    static Terminal systemTerminal(Console console){return console==null?null:new ConsoleTerminal(console);}

    /** İptal veya EOF için null döndürür. Her kayıt açık seçilmeden ve tam plan onaylanmadan plan döndürmez. */
    ExecutionPlan decide(Preview preview,VerifiedPackage source,long revision,Terminal terminal)throws IOException,SQLException {
        Objects.requireNonNull(terminal);if(revision<1)throw new TransferCommands.InputRejected();source.verifyUnchanged();
        var profile=source.manifest().profile();
        if(!source.sha256().equals(preview.packageHash())||!new PreviewHashes().profile(profile).equals(preview.profileHash())||!source.rowIds().equals(preview.rows().keySet()))throw new TransferCommands.InputRejected();
        var ids=new ArrayList<>(preview.rows().keySet());var selected=new HashMap<SourceRowId,RowDecision>();var tables=new HashMap<TableId,TableProfile>();profile.tables().forEach(t->tables.put(t.table(),t));
        emit(terminal,Map.of("kind","SESSION","previewHash",new PreviewHashes().preview(preview),"targetScn",preview.targetScn(),"target",preview.target().identity(),"rowCount",ids.size(),"revision",revision));
        help(terminal);
        while(true) {
            String input=read(terminal,"Komut: ");if(input==null)return null;String[] words=input.trim().split(" +");
            try {
                switch(words[0]) {
                    case "quit"->{arity(words,1);return null;}
                    case "help"->{arity(words,1);help(terminal);}
                    case "list"->{arity(words,2);int page=positive(words[1]);long start=(long)(page-1)*PAGE_SIZE;if(start>=ids.size()&&!(page==1&&ids.isEmpty()))throw new IllegalArgumentException();
                        var rows=new ArrayList<Map<String,Object>>();for(int index=(int)start;index<Math.min(ids.size(),start+PAGE_SIZE);index++)rows.add(row(preview,ids.get(index),index+1,selected.get(ids.get(index))));
                        emit(terminal,Map.of("kind","PAGE","page",page,"pageSize",PAGE_SIZE,"rowCount",ids.size(),"selectedCount",selected.size(),"rows",rows));}
                    case "row"->{arity(words,2);int number=number(words[1],ids.size());var id=ids.get(number-1);var value=row(preview,id,number,selected.get(id));
                        value.put("kind","ROW");value.put("columns",tables.get(id.table()).columns().stream().filter(ColumnRule::included).map(c->Map.of("name",c.name(),"type",c.type(),"masked",c.masked(),"targetGenerated",c.targetGenerated(),"targetGeneratedOnUpdate",c.targetGeneratedOnUpdate())).toList());
                        value.put("relations",profile.relations().stream().filter(r->r.from().equals(id.table())||r.to().equals(id.table())).toList());emit(terminal,value);}
                    case "clear"->{arity(words,2);int number=number(words[1],ids.size());selected.remove(ids.get(number-1));emit(terminal,Map.of("kind","CLEARED","rowNumber",number));}
                    case "choose"->{arity(words,3);int number=number(words[1],ids.size());var id=ids.get(number-1);var action=DecisionAction.valueOf(words[2]);Integer candidate=null;List<String> update=List.of(),nulls=List.of();
                        if(action==DecisionAction.UPDATE||action==DecisionAction.SKIP_REUSE){String value=read(terminal,"Aday numarası: ");if(value==null)return null;candidate=positive(value);}
                        if(action==DecisionAction.UPDATE){String value=read(terminal,"Güncellenecek kolonlar, JSON dizi: ");if(value==null)return null;update=columns(value);value=read(terminal,"NULL ile üzerine yazılmasına izin verilen kolonlar, JSON dizi: ");if(value==null)return null;nulls=columns(value);}
                        RowDecision decision;try{decision=new OperatorChoices().resolve(preview,id,action,candidate,update,nulls);}catch(IOException failure){throw new IllegalArgumentException();}
                        selected.put(id,decision);emit(terminal,Map.of("kind","SELECTED","rowNumber",number,"action",action,"selectedCount",selected.size(),"planValidated",false));}
                    case "show"->{if(words.length<3)throw new IllegalArgumentException();int number=number(words[1],ids.size());var id=ids.get(number-1);Map<String,EncodedValue> values;
                        if(words[2].equals("source")){arity(words,3);values=source.readRow(id).values();}
                        else if(words[2].equals("candidate")){arity(words,4);var candidates=new ConflictConsole().candidates(preview.rows().get(id));values=candidates.get(number(words[3],candidates.size())-1).preimage();}
                        else throw new IllegalArgumentException();
                        String value=read(terminal,"Gösterilecek kolon adı, JSON dizesi: ");if(value==null)return null;var node=parse(value);if(!node.isTextual())throw new IllegalArgumentException();String column=node.textValue();
                        if(tables.get(id.table()).columns().stream().noneMatch(c->c.included()&&c.name().equals(column))||!values.containsKey(column))throw new IllegalArgumentException();
                        String confirmation=read(terminal,"Bu oturumda açık değer gösterilecek. Onay için SHOW "+number+": ");if(confirmation==null)return null;
                        if(!confirmation.equals("SHOW "+number)){emit(terminal,Map.of("kind","NOTICE","code","VALUE_NOT_SHOWN"));break;}
                        source.verifyUnchanged();var detail=value(values.get(column));detail.put("kind","VALUE");detail.put("rowNumber",number);detail.put("column",column);detail.put("side",words[2]);emit(terminal,detail);}
                    case "finish"->{arity(words,1);
                        if(selected.size()!=ids.size()){emit(terminal,Map.of("kind","ERROR","code","DECISION_REQUIRED","remaining",ids.size()-selected.size()));break;}
                        var decisions=DecisionSet.bind(preview,revision,ids.stream().map(selected::get).toList());ExecutionPlan plan;
                        try{plan=new DecisionPlanner().build(preview,decisions,profile,source);}catch(PlanValidationException failure){emit(terminal,Map.of("kind","ERROR","issues",failure.issues().stream().map(issue->Map.of("code",issue.code(),"message",issue.message())).toList()));break;}
                        var counts=new TreeMap<String,Long>();plan.rows().values().forEach(r->counts.merge(r.action().name(),1L,Long::sum));
                        emit(terminal,Map.of("kind","PLAN","planHash",plan.hash(),"target",preview.target().identity(),"actions",counts,"rowCount",ids.size(),"dependencyCount",plan.dependencies().edges().size(),
                            "rowsWithPotentialKeyChanges",plan.potentialChanges().values().stream().filter(c->!c.isEmpty()).count(),"writesDatabase",false));
                        String confirmation=read(terminal,"Yalnız plan dosyasını kaydetmek için planHash değerini yazın: ");if(confirmation==null)return null;
                        if(plan.hash().equals(confirmation)){plan.requireCurrent(preview,decisions,source);return plan;}
                        emit(terminal,Map.of("kind","ERROR","code","CONFIRMATION_REQUIRED"));}
                    default->throw new IllegalArgumentException();
                }
            }catch(IllegalArgumentException failure){emit(terminal,Map.of("kind","ERROR","code","INPUT_REJECTED","message","Komut, kayıt, aday veya kolon seçimi geçersiz. help ile kullanımı görüntüleyin."));}
        }
    }
    private Map<String,Object> row(Preview preview,SourceRowId id,int number,RowDecision selection) {
        var row=preview.rows().get(id);var candidates=new ArrayList<Map<String,Object>>();int candidateNumber=0;
        for(var candidate:new ConflictConsole().candidates(row)) {
            var changed=new TreeSet<String>();row.differences().stream().filter(d->d.target().equals(candidate.target())).forEach(d->changed.add(d.column()));
            candidates.add(Map.of("candidateNumber",++candidateNumber,"table",candidate.target().table(),"keyColumns",candidate.target().key().columns(),"changedColumns",changed));
        }
        var result=new LinkedHashMap<String,Object>();result.put("rowNumber",number);result.put("table",id.table());result.put("status",row.match().status());result.put("reason",row.match().reason());result.put("candidates",candidates);
        result.put("action",selection==null?null:selection.action());result.put("updateColumns",selection==null?List.of():new TreeSet<>(selection.updateColumns()));result.put("nullOverwriteColumns",selection==null?List.of():new TreeSet<>(selection.nullOverwriteColumns()));return result;
    }
    private Map<String,Object> value(EncodedValue value) {
        var result=new LinkedHashMap<String,Object>();result.put("type",value.type());result.put("isNull",value.value()==null&&value.lob()==null);
        if(value.lob()!=null){result.put("lobBytes",value.lob().byteLength());result.put("lobCharacters",value.lob().characterLength());result.put("sha256",value.lob().sha256());result.put("contentShown",false);}
        else {String text=value.value();int count=text==null?0:text.codePointCount(0,text.length());result.put("value",text==null?null:text.substring(0,text.offsetByCodePoints(0,Math.min(count,VALUE_PREVIEW))));result.put("truncated",count>VALUE_PREVIEW);result.put("zoneId",value.zoneId());}
        return result;
    }
    private void help(Terminal terminal)throws IOException {emit(terminal,Map.of("kind","HELP","commands",List.of("list PAGE","row ROW","choose ROW INSERT_NEW|INSERT_PRESERVE|UPDATE|SKIP_REUSE|SKIP_EXCLUDE","clear ROW","show ROW source","show ROW candidate CANDIDATE","finish","quit"),
        "notice","Seçimler kendiliğinden tamamlanmaz. show tek kolonu açık gösterir. finish ilişkileri doğrular ve yalnız şifreli plan dosyasını hazırlar. Yazım için ayrıca apply gerekir."));}
    private void emit(Terminal terminal,Map<String,Object> value)throws IOException {terminal.writeLine(json.writeValueAsString(value));}
    private String read(Terminal terminal,String prompt)throws IOException {String value=terminal.readLine(prompt);if(value!=null&&(value.length()>MAX_LINE||value.chars().anyMatch(Character::isISOControl)))throw new TransferCommands.InputRejected();return value;}
    private JsonNode parse(String text){try{var node=json.readTree(text);if(node==null)throw new IllegalArgumentException();return node;}catch(IOException failure){throw new IllegalArgumentException();}}
    private List<String> columns(String text){var node=parse(text);if(!node.isArray())throw new IllegalArgumentException();var values=new ArrayList<String>();for(var item:node){if(!item.isTextual())throw new IllegalArgumentException();values.add(item.textValue());}return values;}
    private void arity(String[] values,int count){if(values.length!=count)throw new IllegalArgumentException();}
    private int positive(String value){if(!value.matches("[1-9][0-9]{0,8}"))throw new IllegalArgumentException();return Integer.parseInt(value);}
    private int number(String value,int maximum){int result=positive(value);if(result>maximum)throw new IllegalArgumentException();return result;}

    /**
     * Açık ayrıntıların yalnız operatör konsoluna gitmesini sağlar. EOF null ile bildirilir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    interface Terminal {String readLine(String prompt)throws IOException;void writeLine(String value)throws IOException;}
    /**
     * Gerçek Java konsolunu kullanır. Giriş satırını dört Ki karakterle sınırlar ve konsolu kapatmaz.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class ConsoleTerminal implements Terminal {
        private final Console console;ConsoleTerminal(Console console){this.console=console;}
        public String readLine(String prompt)throws IOException {
            console.writer().print(prompt);console.writer().flush();var value=new StringBuilder();int next;
            while((next=console.reader().read())!=-1){if(next=='\n')return value.toString();if(next=='\r')continue;if(value.length()>=MAX_LINE)throw new TransferCommands.InputRejected();value.append((char)next);}
            return value.isEmpty()?null:value.toString();
        }
        public void writeLine(String value)throws IOException {console.writer().println(value);console.writer().flush();if(console.writer().checkError())throw new IOException("Konsol yazılamadı.");}
    }
}
