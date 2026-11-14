package datatransfer.recovery;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Oracle Data Transfer günlük olaylarını en çok 4 MiB UTF-8 JSON çerçevesine dönüştürür.
 * İç içe alanlarda bilinmeyen, eksik, yinelenen veya yanlış tipli veriyi reddeder. Dosya açmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class RunEventCodec {
    private static final Map<String,Class<? extends RunEvent>> TYPES=Map.of("HEADER",RunEvent.Header.class,"DECISIONS",RunEvent.Decisions.class,
        "STATE",RunEvent.State.class,"ALLOCATION",RunEvent.Allocation.class,"FIXED_MAPPING",RunEvent.FixedMapping.class,"BEFORE_IMAGE",RunEvent.BeforeImage.class,"ROW_RESULT",RunEvent.RowResult.class);
    private static final Set<String> NULLABLE=Set.of("RowDecision.target","OracleValue.value","EncodedValue.value","EncodedValue.zoneId","EncodedValue.lob",
        "SourceDatabaseIdentity.containerName","TargetIdentity.containerName");
    private final JsonMapper mapper=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(24)
            .maxStringLength(JournalCrypto.MAX_PLAIN_BYTES).maxNumberLength(128).build()).build())
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS,DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS,
            DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    byte[] encode(RunEvent event)throws IOException {
        try {
            if(event==null)throw invalid();String type=TYPES.entrySet().stream().filter(e->e.getValue()==event.getClass()).map(Map.Entry::getKey).findFirst().orElseThrow();
            var node=mapper.createObjectNode();node.put("type",type);var body=mapper.valueToTree(event);shape(body,event.getClass(),false);node.set("body",body);
            var buffer=new ByteArrayOutputStream();mapper.writeValue(new OutputStream(){
                @Override public void write(int value)throws IOException {if(buffer.size()>=JournalCrypto.MAX_PLAIN_BYTES)throw invalid();buffer.write(value);}
                @Override public void write(byte[] bytes,int start,int count)throws IOException {if(count>JournalCrypto.MAX_PLAIN_BYTES-buffer.size())throw invalid();buffer.write(bytes,start,count);}
            },node);return buffer.toByteArray();
        }catch(IOException|RuntimeException error){throw invalid();}
    }
    RunEvent decode(byte[] bytes)throws IOException {
        try {
            if(bytes==null||bytes.length==0||bytes.length>JournalCrypto.MAX_PLAIN_BYTES)throw invalid();
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            var node=mapper.readTree(text);fields(node,Set.of("type","body"));var tag=node.get("type");
            if(!tag.isTextual())throw invalid();var type=TYPES.get(tag.textValue());if(type==null)throw invalid();
            shape(node.get("body"),type,false);return mapper.treeToValue(node.get("body"),type);
        }catch(IOException|RuntimeException error){throw invalid();}
    }

    /** Yalnız kapalı olay kayıtlarının Java bileşenlerini izler. JSON üzerinden sınıf adı veya keyfi alt tür seçmez. */
    private void shape(JsonNode node,Type type,boolean nullable)throws IOException {
        if(node==null)throw invalid();if(node.isNull()){if(!nullable)throw invalid();return;}
        if(type instanceof ParameterizedType generic) {
            var raw=generic.getRawType();var args=generic.getActualTypeArguments();
            if(raw==List.class||raw==Set.class) {
                if(!node.isArray())throw invalid();var seen=new HashSet<JsonNode>();
                for(var value:node){shape(value,args[0],false);if(raw==Set.class&&!seen.add(value))throw invalid();}return;
            }
            if(raw==Map.class&&args[0]==String.class) {
                if(!node.isObject())throw invalid();var entries=node.fields();
                while(entries.hasNext()){var entry=entries.next();if(entry.getKey().isBlank())throw invalid();shape(entry.getValue(),args[1],false);}return;
            }
            throw invalid();
        }
        if(!(type instanceof Class<?> klass))throw invalid();
        if(klass==String.class||klass==UUID.class||klass.isEnum()){if(!node.isTextual())throw invalid();return;}
        if(klass==int.class){if(!node.isIntegralNumber()||!node.canConvertToInt())throw invalid();return;}
        if(klass==long.class){if(!node.isIntegralNumber()||!node.canConvertToLong())throw invalid();return;}
        if(klass==boolean.class){if(!node.isBoolean())throw invalid();return;}
        if(!klass.isRecord())throw invalid();var components=klass.getRecordComponents();var expected=new HashSet<String>();
        for(var component:components)expected.add(component.getName());fields(node,expected);
        for(var component:components)shape(node.get(component.getName()),component.getGenericType(),NULLABLE.contains(klass.getSimpleName()+"."+component.getName()));
    }
    private void fields(JsonNode node,Set<String> expected)throws IOException {
        if(node==null||!node.isObject())throw invalid();var actual=new HashSet<String>();node.fieldNames().forEachRemaining(actual::add);if(!actual.equals(expected))throw invalid();
    }
    private IOException invalid(){return new IOException("İşlem günlüğü olayı geçersiz veya boyut sınırının dışında.");}
}
