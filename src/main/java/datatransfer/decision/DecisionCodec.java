package datatransfer.decision;

import datatransfer.model.*;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;

/**
 * Oracle Data Transfer kararlarını sınırlı UTF-8 satır akışına çevirir ve kapalı alan sözleşmesini doğrular.
 * Dosya açmaz veya şifreleme yapmaz. Kalıcı kullanımda akış şifreli journal tarafından korunmalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class DecisionCodec {
    private static final int MAX_LINE=TransferLimits.defaults().maxRowBytes();
    private final JsonMapper mapper=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(24)
            .maxStringLength(MAX_LINE).maxNumberLength(128).build()).build())
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS,DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    /** Başlık ve karar satırlarını toplam byte sınırı içinde yazar. Verilen akışı kapatmaz. */
    public void write(DecisionSet decisions,OutputStream output,long maxBytes)throws IOException {
        limit(maxBytes);Objects.requireNonNull(decisions);Objects.requireNonNull(output);
        var header=new Header(decisions.formatVersion(),decisions.revision(),decisions.packageHash(),decisions.profileHash(),decisions.previewHash(),decisions.target(),decisions.rows().size());
        long written=0;
        try {
            var node=mapper.valueToTree(header);headerShape(node);byte[] bytes=encode(node);
            if(bytes.length>maxBytes)throw invalid();output.write(bytes);written+=bytes.length;
            for(var row:decisions.rows()) {
                node=mapper.valueToTree(row);rowShape(node);bytes=encode(node);
                if(bytes.length>maxBytes-written)throw invalid();output.write(bytes);written+=bytes.length;
            }
        } catch(IOException|IllegalArgumentException error){throw invalid();}
    }

    /** Sürüm, satır sayısı, tipler ve boyut sınırını doğrular. Eksik veya fazla satırı reddeder. */
    public DecisionSet read(InputStream input,long maxBytes)throws IOException {
        limit(maxBytes);Objects.requireNonNull(input);var reader=new Frames(input,maxBytes);
        try {
            var node=reader.next();headerShape(node);var header=mapper.treeToValue(node,Header.class);
            var rows=new ArrayList<RowDecision>();var ids=new HashSet<SourceRowId>();
            for(long i=0;i<header.rowCount();i++) {
                node=reader.next();rowShape(node);var row=mapper.treeToValue(node,RowDecision.class);
                if(!ids.add(row.source()))throw invalid();rows.add(row);
            }
            if(reader.next()!=null)throw invalid();
            return new DecisionSet(header.formatVersion(),header.revision(),header.packageHash(),header.profileHash(),header.previewHash(),header.target(),rows);
        } catch(IOException|IllegalArgumentException error){throw invalid();}
    }
    private byte[] encode(JsonNode node)throws IOException {
        var buffer=new ByteArrayOutputStream();
        mapper.writeValue(new OutputStream(){
            @Override public void write(int value)throws IOException{if(buffer.size()>=MAX_LINE-1)throw invalid();buffer.write(value);}
            @Override public void write(byte[] data,int offset,int count)throws IOException{if(count>MAX_LINE-1-buffer.size())throw invalid();buffer.write(data,offset,count);}
        },node);
        buffer.write('\n');return buffer.toByteArray();
    }
    private void headerShape(JsonNode node)throws IOException {
        fields(node,"formatVersion","revision","packageHash","profileHash","previewHash","target","rowCount");
        integer(node.get("formatVersion"),1,1);integer(node.get("revision"),1,Long.MAX_VALUE);
        integer(node.get("rowCount"),0,TransferLimits.defaults().maxRows());
        for(String name:List.of("packageHash","profileHash","previewHash")) {
            text(node.get(name),false);if(!node.get(name).textValue().matches("[0-9a-f]{64}"))throw invalid();
        }
        var target=node.get("target");fields(target,"dbUniqueName","dbName","containerName","serviceName","sessionUser","currentSchema","databaseMajorVersion","databaseVersion","driverVersion");
        for(String name:List.of("dbUniqueName","dbName","serviceName","sessionUser","currentSchema","databaseVersion","driverVersion"))text(target.get(name),false);
        text(target.get("containerName"),true);integer(target.get("databaseMajorVersion"),1,Integer.MAX_VALUE);
    }
    private void rowShape(JsonNode node)throws IOException {
        fields(node,"source","action","target","updateColumns","nullOverwriteColumns");text(node.get("action"),false);
        var source=node.get("source");fields(source,"source","table","key");
        var database=source.get("source");fields(database,"databaseUniqueName","databaseName","containerName");
        text(database.get("databaseUniqueName"),false);text(database.get("databaseName"),false);text(database.get("containerName"),true);
        table(source.get("table"));key(source.get("key"));
        var target=node.get("target");if(!target.isNull()){fields(target,"table","key");table(target.get("table"));key(target.get("key"));}
        strings(node.get("updateColumns"));strings(node.get("nullOverwriteColumns"));
    }
    private void key(JsonNode node)throws IOException {
        fields(node,"columns","values");strings(node.get("columns"));var values=node.get("values");
        if(!values.isArray()||values.isEmpty()||values.size()!=node.get("columns").size())throw invalid();
        for(var value:values){fields(value,"type","value");text(value.get("type"),false);text(value.get("value"),false);}
    }
    private void table(JsonNode node)throws IOException{fields(node,"owner","name");text(node.get("owner"),false);text(node.get("name"),false);}
    private void strings(JsonNode node)throws IOException {
        if(node==null||!node.isArray())throw invalid();var seen=new HashSet<String>();
        for(var value:node){text(value,false);if(!seen.add(value.textValue()))throw invalid();}
    }
    private void fields(JsonNode node,String... names)throws IOException {
        if(node==null||!node.isObject())throw invalid();var actual=new HashSet<String>();node.fieldNames().forEachRemaining(actual::add);
        if(!actual.equals(Set.of(names)))throw invalid();
    }
    private void text(JsonNode node,boolean nullable)throws IOException {
        if(node==null||!(node.isTextual()||nullable&&node.isNull()))throw invalid();
    }
    private void integer(JsonNode node,long minimum,long maximum)throws IOException {
        if(node==null||!node.isIntegralNumber()||!node.canConvertToLong()||node.longValue()<minimum||node.longValue()>maximum)throw invalid();
    }
    private void limit(long maxBytes){if(maxBytes<1||maxBytes>TransferLimits.defaults().maxUncompressedBytes())throw new IllegalArgumentException("Karar akışı boyut sınırı geçersiz.");}
    private IOException invalid(){return new IOException("Karar akışı geçersiz, eksik veya boyut sınırının dışında.");}

    /**
     * Karar satırlarının sürümünü, sayısını ve incelenen hedefle bağını taşır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Header(int formatVersion,long revision,String packageHash,String profileHash,String previewHash,TargetIdentity target,long rowCount){}

    /**
     * Toplam byte sayısını ve her satırın sınırını tüm karar ağacını belleğe almadan denetler.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private final class Frames {
        private final InputStream input;
        private final long maximum;
        private long consumed;
        Frames(InputStream input,long maximum){this.input=new BufferedInputStream(input,8192);this.maximum=maximum;}
        JsonNode next()throws IOException {
            var buffer=new ByteArrayOutputStream();int value;
            while((value=input.read())!=-1) {
                if(++consumed>maximum||buffer.size()>=MAX_LINE)throw invalid();buffer.write(value);
                if(value=='\n') {
                    String line=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(buffer.toByteArray())).toString();
                    return mapper.readTree(line);
                }
            }
            if(buffer.size()!=0)throw invalid();return null;
        }
    }
}
