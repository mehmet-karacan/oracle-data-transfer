package datatransfer.cli;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import datatransfer.conflict.PreviewHashes;
import datatransfer.model.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;

/**
 * Oracle Data Transfer trigger onayını paket ve güncel hedef metadata özetine bağlar.
 * Yalnız görünür etkin trigger'ların açıkça seçilmiş özetlerini kabul eder. Onay üretmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class TriggerApprovals {
    private static final int MAX_BYTES=1_048_576;
    private final JsonMapper json=JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(4).maxStringLength(64).maxNumberLength(8).build()).build())
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
            DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES,DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    /** En fazla bir MiB UTF-8 belge okur. Eksik, eski ve ilgisiz onayı ham girdiyi açıklamadan reddeder. */
    Set<String> read(Path path,String packageHash,MetadataSnapshot metadata)throws IOException {
        try {
            byte[] bytes;try(var input=Files.newInputStream(path)){bytes=input.readNBytes(MAX_BYTES+1);}
            if(bytes.length>MAX_BYTES)throw new IllegalArgumentException();
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            var document=json.readValue(text,Document.class);
            if(document.formatVersion()!=1||metadata.side()!=MetadataSide.TARGET||!packageHash.equals(document.packageHash())
                    ||!new PreviewHashes().metadata(metadata).equals(document.metadataHash()))throw new IllegalArgumentException();
            var available=new HashSet<String>();metadata.tables().values().forEach(table->table.triggers().stream().filter(t->t.enabled()&&t.bodyVisible()).forEach(t->available.add(t.bodyHash())));
            var approved=new HashSet<String>();
            for(String hash:document.approvedTriggerHashes())if(hash==null||!hash.matches("[0-9a-f]{64}")||!available.contains(hash)||!approved.add(hash))throw new IllegalArgumentException();
            return Set.copyOf(approved);
        }catch(IOException|RuntimeException failure){throw new IOException("Trigger onayı doğrulanamadı.");}
    }
    /** Hiçbir trigger'ı seçmeden operatörün dolduracağı bağlı belgeyi verir. */
    Map<String,Object> template(String packageHash,MetadataSnapshot metadata)throws IOException {
        return Map.of("formatVersion",1,"packageHash",packageHash,"metadataHash",new PreviewHashes().metadata(metadata),"approvedTriggerHashes",List.of());
    }
    /**
     * Onay dosyasının sürümünü, kapsam özetlerini ve operatörün seçtiği trigger özetlerini okur.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Document(int formatVersion,String packageHash,String metadataHash,List<String> approvedTriggerHashes){}
}
