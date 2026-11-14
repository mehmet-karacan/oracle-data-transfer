package datatransfer.archive;

import java.io.*;
import java.util.*;
import java.nio.*;
import java.nio.charset.*;
import datatransfer.model.*;
import datatransfer.profile.ProfileLoader;
import datatransfer.oracle.OracleCapabilities;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * Oracle Data Transfer manifestini kapalı ve boyutu sınırlı JSON sözleşmesiyle okur ve yazar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ManifestCodec {
    private static final int MAX_BYTES=8*1024*1024;
    private final JsonMapper mapper=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(48).maxStringLength(MAX_BYTES).maxNumberLength(256).build()).build())
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS,DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
            DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS,DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS,DeserializationFeature.USE_BIG_INTEGER_FOR_INTS)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    private final ProfileLoader profiles=new ProfileLoader();
    /** Yapısal olarak doğrulanan manifesti imzalanacak UTF-8 baytlarına çevirir. */
    public byte[] encode(PackageManifest manifest)throws IOException {
        try {
            var buffer=new ByteArrayOutputStream();
            mapper.writeValue(new OutputStream(){
                @Override public void write(int value)throws IOException{if(buffer.size()>=MAX_BYTES)throw invalid();buffer.write(value);}
                @Override public void write(byte[] bytes,int offset,int count)throws IOException{if(count>MAX_BYTES-buffer.size())throw invalid();buffer.write(bytes,offset,count);}
            },manifest);
            byte[] bytes=buffer.toByteArray();decode(bytes);return bytes;
        } catch(IOException|RuntimeException error){throw invalid();}
    }
    /** İmzası ayrıca doğrulanmış manifest baytlarının profil, metadata ve toplamlarını denetler. */
    public PackageManifest decode(byte[] bytes)throws IOException {
        try {
            if(bytes==null||bytes.length>MAX_BYTES)throw invalid();
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            var tree=mapper.readTree(text);if(tree==null||!tree.isObject()||!tree.has("profile"))throw invalid();
            profiles.parse(mapper.writeValueAsString(tree.get("profile")));
            // Önceki profil baytları aynı anlamı korur. İsteğe bağlı üretim izinleri eksikse false olur.
            for(var table:tree.get("profile").get("tables"))for(var column:table.get("columns")) {
                if(!column.has("targetGenerated"))((com.fasterxml.jackson.databind.node.ObjectNode)column).put("targetGenerated",false);
                if(!column.has("targetGeneratedOnUpdate"))((com.fasterxml.jackson.databind.node.ObjectNode)column).put("targetGeneratedOnUpdate",false);
            }
            var manifest=mapper.treeToValue(tree,PackageManifest.class);validate(manifest);return manifest;
        } catch(IOException|RuntimeException error){throw invalid();}
    }
    private void validate(PackageManifest manifest)throws IOException {
        if(manifest.formatVersion()!=1||manifest.packageId()==null||manifest.sourceScn()<=0||manifest.source()==null)throw invalid();
        var source=manifest.source();
        if(source.dbName()==null||source.dbName().isBlank()||source.dbUniqueName()==null||source.dbUniqueName().isBlank()
            ||!OracleIdentifier.valid(source.currentSchema())||!OracleIdentifier.valid(source.sessionUser()))throw invalid();
        var profile=manifest.profile();var limits=profile.limits();
        if(manifest.rowCount()<0||manifest.rowCount()>limits.maxRows()||manifest.payloadBytes()<0||manifest.payloadBytes()>limits.maxUncompressedBytes())throw invalid();
        var expected=new HashSet<TableId>();profile.tables().forEach(table->expected.add(table.table()));
        var actual=new HashSet<TableId>();
        for(var table:manifest.tables()) {
            if(!actual.add(table.table()))throw invalid();
            if(table.columns().size()>1024)throw invalid();
            for(var column:table.columns().entrySet()) {
                if(!column.getKey().equals(column.getValue().name()))throw invalid();validateColumn(column.getValue());
            }
        }
        if(!actual.equals(expected))throw invalid();var sequenceIds=new HashSet<TableId>();
        for(var sequence:manifest.sequences())if(sequence.sequence()==null||!sequenceIds.add(sequence.sequence())
            ||!OracleIdentifier.valid(sequence.sequence().owner())||!OracleIdentifier.valid(sequence.sequence().name()))throw invalid();
        if(!new OracleCapabilities().check(manifest.sourceMetadata(),profile).supported())throw invalid();
        var counted=new HashSet<TableId>();long rows=0;
        for(var count:manifest.tableCounts()) {
            if(!counted.add(count.table())||count.rows()<0||count.rows()>limits.maxRows())throw invalid();rows=Math.addExact(rows,count.rows());
        }
        if(!counted.equals(expected)||rows!=manifest.rowCount()||manifest.chunks().size()>8191)throw invalid();
        var nextParts=new HashMap<String,Integer>();var groupBytes=new HashMap<String,Long>();var emptyGroups=new HashSet<String>();long total=0,rowBytes=0;
        for(int i=0;i<manifest.chunks().size();i++) {
            var chunk=manifest.chunks().get(i);
            if(chunk.sequence()!=i||chunk.kind()==null||!Set.of("ROWS","LOB").contains(chunk.kind())||chunk.contentId()==null||!chunk.contentId().matches("[A-Za-z0-9_-]{1,128}")
                ||chunk.part()<0||chunk.plainBytes()<0||chunk.plainBytes()>limits.chunkBytes()||chunk.sha256()==null||!chunk.sha256().matches("[0-9a-f]{64}"))throw invalid();
            if("ROWS".equals(chunk.kind())&&(!"rows".equals(chunk.contentId())||chunk.plainBytes()==0))throw invalid();
            String group=chunk.kind()+"/"+chunk.contentId();
            if(chunk.part()!=nextParts.getOrDefault(group,0))throw invalid();nextParts.put(group,chunk.part()+1);
            long groupSize=groupBytes.getOrDefault(group,0L)+chunk.plainBytes();groupBytes.put(group,groupSize);
            if(chunk.plainBytes()==0)emptyGroups.add(group);
            if("LOB".equals(chunk.kind())&&groupSize>limits.maxLobBytes())throw invalid();
            total+=chunk.plainBytes();if("ROWS".equals(chunk.kind()))rowBytes+=chunk.plainBytes();
        }
        for(String group:emptyGroups)if(nextParts.get(group)!=1)throw invalid();
        if(total!=manifest.payloadBytes()||rowBytes<manifest.rowCount()||(manifest.rowCount()==0&&!manifest.chunks().isEmpty()))throw invalid();
    }
    // Kaynak şema imzalı olsa da satır dönüşümünde sınırsız ölçek veya uzunluk kullanılamaz.
    private void validateColumn(ColumnMetadata column)throws IOException {
        if(column.dataLength()<0||column.dataLength()>1_048_576||column.charLength()<0||column.charLength()>32767)throw invalid();
        var type=new OracleCapabilities().supportedType(column).orElse(null);
        if(type==OracleType.NUMBER) {
            if(column.precision()!=null&&(column.precision()<1||column.precision()>38))throw invalid();
            if(column.scale()!=null&&(column.scale()< -84||column.scale()>127))throw invalid();
        } else if(type==OracleType.TIMESTAMP||type==OracleType.TIMESTAMP_WITH_TIME_ZONE) {
            if(column.scale()!=null&&(column.scale()<0||column.scale()>9))throw invalid();
        }
    }
    private IOException invalid(){return new IOException("Paket manifesti eksik, uyumsuz veya boyut sınırının dışında.");}
}
