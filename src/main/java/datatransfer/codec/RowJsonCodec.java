package datatransfer.codec;

import datatransfer.model.RowEnvelope;
import java.io.*;
import java.util.*;
import java.nio.*;
import java.nio.charset.*;
import datatransfer.model.TransferLimits;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * Sürümlü tipli kayıtları boyutu sınırlı UTF-8 NDJSON satırlarına dönüştürür.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class RowJsonCodec {
    private final JsonMapper mapper=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(32)
            .maxStringLength(TransferLimits.defaults().maxRowBytes()).maxNumberLength(128).build()).build())
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS,DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    /** Satır sonu dahil verilen sınırı aşmayan tek NDJSON satırı üretir. */
    public byte[] encode(RowEnvelope row,int maxBytes)throws IOException {
        limit(maxBytes);Objects.requireNonNull(row);var buffer=new ByteArrayOutputStream(Math.min(8192,maxBytes));
        try {
            mapper.writeValue(new OutputStream(){
                @Override public void write(int value)throws IOException{if(buffer.size()>=maxBytes-1)throw invalid();buffer.write(value);}
                @Override public void write(byte[] data,int offset,int count)throws IOException{if(count>maxBytes-1-buffer.size())throw invalid();buffer.write(data,offset,count);}
            },row);
            buffer.write('\n');return buffer.toByteArray();
        } catch(IOException|IllegalArgumentException error){throw invalid();}
    }
    /** Tek satırı okur. Temiz EOF için boş sonuç, yarım veya geçersiz satır için hata döndürür. */
    public Optional<RowEnvelope> readNext(InputStream input,int maxBytes)throws IOException {
        limit(maxBytes);var buffer=new ByteArrayOutputStream(Math.min(8192,maxBytes));
        int next;
        while((next=input.read())!=-1) {
            if(buffer.size()>=maxBytes)throw invalid();buffer.write(next);
            if(next=='\n') {
                try {
                    String json=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(buffer.toByteArray())).toString();
                    var node=mapper.readTree(json);shape(node);
                    return Optional.of(mapper.treeToValue(node,RowEnvelope.class));
                } catch(IOException|IllegalArgumentException error){throw invalid();}
            }
        }
        if(buffer.size()!=0)throw invalid();return Optional.empty();
    }
    private void shape(JsonNode node)throws IOException {
        fields(node,"formatVersion","id","values");if(!node.get("formatVersion").isIntegralNumber())throw invalid();
        var id=node.get("id");fields(id,"source","table","key");
        var source=id.get("source");fields(source,"databaseUniqueName","databaseName","containerName");
        text(source.get("databaseUniqueName"),false);text(source.get("databaseName"),false);text(source.get("containerName"),true);
        var table=id.get("table");fields(table,"owner","name");text(table.get("owner"),false);text(table.get("name"),false);
        var key=id.get("key");fields(key,"columns","values");
        if(!key.get("columns").isArray()||!key.get("values").isArray())throw invalid();
        for(var column:key.get("columns"))text(column,false);
        for(var value:key.get("values")){fields(value,"type","value");text(value.get("type"),false);text(value.get("value"),false);}
        if(!node.get("values").isObject())throw invalid();
        for(var value:node.get("values")) {
            fields(value,"type","value","zoneId","lob");text(value.get("type"),false);text(value.get("value"),true);text(value.get("zoneId"),true);
            var lob=value.get("lob");
            if(!lob.isNull()) {
                fields(lob,"id","byteLength","characterLength","sha256");text(lob.get("id"),false);text(lob.get("sha256"),false);
                if(!lob.get("byteLength").isIntegralNumber()||!lob.get("characterLength").isIntegralNumber())throw invalid();
            }
        }
    }
    private void fields(JsonNode node,String... names)throws IOException {
        if(node==null||!node.isObject())throw invalid();
        var actual=new HashSet<String>();node.fieldNames().forEachRemaining(actual::add);
        if(!actual.equals(Set.of(names)))throw invalid();
    }
    private void text(JsonNode node,boolean nullable)throws IOException { if(node==null||(!node.isTextual()&&!(nullable&&node.isNull())))throw invalid(); }
    private void limit(int maximum){if(maximum<1||maximum>TransferLimits.defaults().maxRowBytes())throw new IllegalArgumentException("Satır sınırı geçersiz.");}
    private IOException invalid(){return new IOException("Tipli NDJSON satırı geçersiz, eksik veya boyut sınırının dışında.");}
}
