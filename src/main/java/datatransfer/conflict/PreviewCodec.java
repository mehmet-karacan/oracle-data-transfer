package datatransfer.conflict;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import datatransfer.model.*;
import datatransfer.profile.ValidationIssue;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.time.Instant;
import java.util.*;

/**
 * Oracle Data Transfer önizlemesini özgün SCN ve hash bağlarıyla sınırlı UTF-8 satır akışına dönüştürür.
 * Dosya veya veritabanı açmaz. Kalıcı kullanımdaki açık akış şifreli operatör belgesinin içinde tutulmalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class PreviewCodec {
    private static final int MAX_FRAME=8*1024*1024;
    private final PreviewHashes hashes=new PreviewHashes();
    private final JsonMapper json=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).streamReadConstraints(StreamReadConstraints.builder()
            .maxNestingDepth(32).maxStringLength(MAX_FRAME).maxNumberLength(128).build()).build())
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
            DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS,DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
            DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    /** Metadata başlığını ve her kaydı ayrı satırda yazar. Çağıranın akışını kapatmaz. */
    public void write(Preview preview,OutputStream output,long maximum)throws IOException {
        try {
            limit(maximum);validate(preview);var target=preview.target();var references=new ArrayList<ReferenceGroup>();
            preview.references().incoming().forEach((parent,relations)->references.add(new ReferenceGroup(parent,relations)));
            var header=new Header(1,preview.packageHash(),preview.profileHash(),preview.metadataHash(),hashes.preview(preview),
                preview.targetScn(),target.identity(),new ArrayList<>(target.tables().values()),new ArrayList<>(target.sequences().values()),
                target.issues(),target.inspectedAt().toString(),preview.approvedTriggerHashes(),preview.references().complete(),references,preview.rows().size());
            byte[] bytes=encode(header);long written=bytes.length;if(written>maximum)throw invalid();output.write(bytes);
            for(var entry:preview.rows().entrySet()) {
                if(!entry.getKey().equals(entry.getValue().match().source()))throw invalid();
                bytes=encode(entry.getValue());if(bytes.length>maximum-written)throw invalid();output.write(bytes);written+=bytes.length;
            }
        }catch(IOException|RuntimeException failure){throw invalid();}
    }

    /** Tam akış, metadata ve önizleme özeti aynıysa özgün önizlemeyi verir. Yeni SCN veya yeni karar üretmez. */
    public Preview read(InputStream input,long maximum)throws IOException {
        try {
            limit(maximum);var frames=new Frames(input,maximum);var header=frames.read(Header.class);
            if(header==null||header.formatVersion()!=1||header.targetScn()<1||header.rowCount()<0||header.rowCount()>TransferLimits.defaults().maxRows())throw invalid();
            for(String hash:List.of(header.packageHash(),header.profileHash(),header.metadataHash(),header.previewHash()))requireHash(hash);
            var tables=new LinkedHashMap<TableId,TableMetadata>();for(var table:header.tables())if(tables.putIfAbsent(table.table(),table)!=null)throw invalid();
            var sequences=new LinkedHashMap<TableId,SequenceMetadata>();for(var sequence:header.sequences())if(sequences.putIfAbsent(sequence.sequence(),sequence)!=null)throw invalid();
            var metadata=new MetadataSnapshot(header.target(),MetadataSide.TARGET,tables,sequences,header.issues(),Instant.parse(header.inspectedAt()));
            var incoming=new LinkedHashMap<TableId,List<ForeignKeyMetadata>>();
            for(var group:header.references())if(incoming.putIfAbsent(group.parent(),group.relations())!=null)throw invalid();
            var rows=new LinkedHashMap<SourceRowId,RowPreview>();
            for(int index=0;index<header.rowCount();index++) {
                var row=frames.read(RowPreview.class);if(row==null||rows.putIfAbsent(row.match().source(),row)!=null)throw invalid();
            }
            if(frames.read(RowPreview.class)!=null)throw invalid();
            var result=new Preview(header.packageHash(),header.profileHash(),header.metadataHash(),metadata,header.targetScn(),rows,
                header.approvedTriggerHashes(),new ReferenceCatalog(header.referencesComplete(),incoming));
            validate(result);if(!hashes.preview(result).equals(header.previewHash()))throw invalid();return result;
        }catch(IOException|RuntimeException failure){throw invalid();}
    }
    private void validate(Preview preview)throws IOException {
        requireHash(preview.packageHash());requireHash(preview.profileHash());requireHash(preview.metadataHash());
        if(preview.targetScn()<1||preview.rows().size()>TransferLimits.defaults().maxRows()||preview.target().side()!=MetadataSide.TARGET
            ||preview.target().identity()==null||!preview.references().incoming().keySet().equals(preview.target().tables().keySet())
            ||!hashes.metadata(preview.target()).equals(preview.metadataHash()))throw invalid();
        for(String hash:preview.approvedTriggerHashes())requireHash(hash);
        for(var row:preview.rows().values())for(var candidate:row.match().candidates()) {
            var table=preview.target().tables().get(candidate.target().table());
            if(table==null||!table.columns().keySet().containsAll(candidate.preimage().keySet()))throw invalid();
        }
    }
    private byte[] encode(Object value)throws IOException {
        var buffer=new ByteArrayOutputStream();json.writeValue(new OutputStream(){
            @Override public void write(int value)throws IOException {if(buffer.size()>=MAX_FRAME-1)throw invalid();buffer.write(value);}
            @Override public void write(byte[] data,int offset,int count)throws IOException {if(count>MAX_FRAME-1-buffer.size())throw invalid();buffer.write(data,offset,count);}
        },value);buffer.write('\n');return buffer.toByteArray();
    }
    private void requireHash(String value)throws IOException {if(value==null||!value.matches("[0-9a-f]{64}"))throw invalid();}
    private void limit(long value)throws IOException {if(value<1||value>TransferLimits.defaults().maxUncompressedBytes())throw invalid();}
    private IOException invalid(){return new IOException("Önizleme akışı geçersiz, değişmiş, eksik veya boyut sınırının dışında.");}

    /**
     * Hedef metadata listesini, özgün karşılaştırma anını ve satır sayısını kapalı başlıkta taşır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Header(int formatVersion,String packageHash,String profileHash,String metadataHash,String previewHash,long targetScn,
        TargetIdentity target,List<TableMetadata> tables,List<SequenceMetadata> sequences,List<ValidationIssue> issues,String inspectedAt,
        Set<String> approvedTriggerHashes,boolean referencesComplete,List<ReferenceGroup> references,int rowCount){}
    /**
     * Bileşik nesne kimliğini JSON alan adına çevirmeden hedefe gelen referans listesini saklar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record ReferenceGroup(TableId parent,List<ForeignKeyMetadata> relations) {
        private ReferenceGroup {Objects.requireNonNull(parent);relations=List.copyOf(relations);}
    }
    /**
     * Sekiz MiB satır ve toplam belge sınırını okuma sırasında uygular. Eksik son satırı reddeder.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private final class Frames {
        private final InputStream input;private final long maximum;private long consumed;
        Frames(InputStream input,long maximum){this.input=new BufferedInputStream(input,8192);this.maximum=maximum;}
        <T>T read(Class<T> type)throws IOException {
            var buffer=new ByteArrayOutputStream();int value;
            while((value=input.read())!=-1) {
                if(++consumed>maximum||buffer.size()>=MAX_FRAME)throw invalid();buffer.write(value);
                if(value=='\n') {
                    String line=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(buffer.toByteArray())).toString();
                    T result=json.readValue(line,type);if(result==null)throw invalid();return result;
                }
            }
            if(buffer.size()!=0)throw invalid();return null;
        }
    }
}
