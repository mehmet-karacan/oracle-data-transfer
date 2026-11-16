package datatransfer.cli;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.model.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;

/**
 * Oracle Data Transfer operatörünün kayıt ve aday numaralı açık seçimlerini özgün önizlemeye bağlar.
 * Eksik kararı tamamlamaz. İş kuralı ve ilişki uygunluğu ayrıca DecisionPlanner tarafından doğrulanmalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OperatorChoices {
    private static final int MAX_LINE=1024*1024;
    private final JsonMapper json=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8).maxStringLength(1024).maxNumberLength(24).build()).build())
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS,DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
            DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS,DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    /** Her kayıt için bir karar ister. Ham girdiyi hata çıktısına taşımaz ve verilen akışı kapatmaz. */
    public DecisionSet read(InputStream input,Preview preview)throws IOException {
        try {
            var frames=new Frames(input);var header=frames.read(Header.class);
            if(header==null||header.formatVersion()!=1||header.revision()<1||!new PreviewHashes().preview(preview).equals(header.previewHash()))throw invalid();
            var sources=new ArrayList<>(preview.rows().keySet());var selected=new HashMap<SourceRowId,RowDecision>();Choice choice;
            while((choice=frames.read(Choice.class))!=null) {
                if(choice.rowNumber()<1||choice.rowNumber()>sources.size()||choice.action()==null)throw invalid();var id=sources.get(choice.rowNumber()-1);
                var decision=resolve(preview,id,choice.action(),choice.candidateNumber(),choice.updateColumns(),choice.nullOverwriteColumns());
                if(selected.putIfAbsent(id,decision)!=null)throw invalid();
            }
            if(selected.size()!=sources.size())throw invalid();
            return DecisionSet.bind(preview,header.revision(),sources.stream().map(selected::get).toList());
        }catch(IOException|RuntimeException failure){throw invalid();}
    }
    /** Dosya ve konsol seçimini aynı aday ve kolon sözleşmesiyle çözer. İş kuralı onayı ayrıca yapılır. */
    RowDecision resolve(Preview preview,SourceRowId id,DecisionAction action,Integer candidateNumber,List<String> updateColumns,List<String> nullColumns)throws IOException {
        if(!preview.rows().containsKey(id)||action==null)throw invalid();
        Set<String> update=columns(updateColumns),nulls=columns(nullColumns);
        if(!update.containsAll(nulls)||action!=DecisionAction.UPDATE&&(!update.isEmpty()||!nulls.isEmpty())||action==DecisionAction.UPDATE&&update.isEmpty())throw invalid();
        TargetRowId target=null;
        if(action==DecisionAction.UPDATE||action==DecisionAction.SKIP_REUSE) {
            var candidates=new ConflictConsole().candidates(preview.rows().get(id));
            if(candidateNumber==null||candidateNumber<1||candidateNumber>candidates.size())throw invalid();target=candidates.get(candidateNumber-1).target();
        }else if(candidateNumber!=null)throw invalid();
        return new RowDecision(id,action,target,update,nulls);
    }
    private Set<String> columns(List<String> names)throws IOException {
        if(names==null)throw invalid();var result=new LinkedHashSet<String>();
        for(String name:names)if(!OracleIdentifier.valid(name)||!result.add(name))throw invalid();return Set.copyOf(result);
    }
    private IOException invalid(){return new IOException("Operatör seçimleri eksik, yinelenmiş veya bu önizlemeyle uyumsuz.");}
    /**
     * Operatör seçim dosyasının sürümünü ve incelenen önizleme kimliğini taşır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Header(int formatVersion,String previewHash,long revision){}
    /**
     * Tek kaydın açık eylemini, hedef adayını ve kolon bazlı güncelleme izinlerini okur.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Choice(int rowNumber,DecisionAction action,Integer candidateNumber,List<String> updateColumns,List<String> nullOverwriteColumns){}
    /**
     * Satırları toplam bir GiB ve satır başına bir MiB sınırında UTF-8 olarak okur.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private final class Frames {
        private final InputStream input;private long consumed;
        Frames(InputStream input){this.input=new BufferedInputStream(input,8192);}
        <T>T read(Class<T> type)throws IOException {
            var buffer=new ByteArrayOutputStream();int value;
            while((value=input.read())!=-1) {
                if(++consumed>TransferLimits.defaults().maxUncompressedBytes()||buffer.size()>=MAX_LINE)throw invalid();buffer.write(value);
                if(value=='\n') {
                    String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(buffer.toByteArray())).toString();
                    T result=json.readValue(text,type);if(result==null)throw invalid();return result;
                }
            }
            if(buffer.size()!=0)throw invalid();return null;
        }
    }
}
