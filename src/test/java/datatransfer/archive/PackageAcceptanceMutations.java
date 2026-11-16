package datatransfer.archive;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer kabul testi için gerçek tek parçalı pakette ayrı doğrulama hataları üretir.
 * Yalnız yeni test dosyasına yazar. Bozuk etiket için manifest özeti ve imzası geçerli tutulur.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
public final class PackageAcceptanceMutations {
    private PackageAcceptanceMutations(){}
    /** Geçerli kaynak test paketinden tek bir bozulma üretir. Ürün dağıtımına dahil edilmez. */
    public static void write(Path source,Path output,Kind kind,KeyProvider keys)throws Exception {
        assertFalse(Files.exists(output));assertTrue(Files.size(source)<20*1024*1024);
        if(kind==Kind.TRUNCATED){byte[] bytes=Files.readAllBytes(source);assertTrue(bytes.length>1);Files.write(output,Arrays.copyOf(bytes,bytes.length-1),StandardOpenOption.CREATE_NEW);return;}
        var crypto=new JoseCodec();
        try(var archive=FramedArchive.open(source)) {
            assertEquals(1,archive.chunkCount());var context=new CryptoContext(archive.packageId(),-1,"MANIFEST");
            String signed=new String(crypto.decrypt(new String(archive.readManifest(),StandardCharsets.US_ASCII),context,keys,12*1024*1024),StandardCharsets.US_ASCII);
            var manifest=new ManifestCodec().decode(crypto.verify(signed,archive.packageId(),keys));assertEquals(1,manifest.chunks().size());
            byte[] chunk=archive.readChunk(0),encryptedManifest=archive.readManifest();
            if(kind==Kind.CORRUPT_AUTH_TAG) {
                var descriptor=manifest.chunks().getFirst();assertEquals("ROWS",descriptor.kind());var chunkContext=new CryptoContext(archive.packageId(),0,"ROWS");
                assertTrue(crypto.decrypt(new String(chunk,StandardCharsets.US_ASCII),chunkContext,keys,4*1024*1024).length>0);
                String[] parts=new String(chunk,StandardCharsets.US_ASCII).split("\\.",-1);assertEquals(5,parts.length);parts[4]=flip(parts[4],16);
                String broken=String.join(".",parts);assertThrows(IOException.class,()->crypto.decrypt(broken,chunkContext,keys,4*1024*1024));chunk=broken.getBytes(StandardCharsets.US_ASCII);
                var changed=new ChunkDescriptor(descriptor.sequence(),descriptor.kind(),descriptor.contentId(),descriptor.part(),descriptor.plainBytes(),PackageDigests.sha256(chunk));
                var bound=new PackageManifest(manifest.formatVersion(),manifest.packageId(),manifest.profile(),manifest.source(),manifest.sourceScn(),manifest.tables(),manifest.sequences(),List.of(changed),manifest.tableCounts(),manifest.rowCount(),manifest.payloadBytes());
                signed=crypto.sign(new ManifestCodec().encode(bound),archive.packageId(),keys.signing("sender"));
                assertArrayEquals(new ManifestCodec().encode(bound),crypto.verify(signed,archive.packageId(),keys));
                encryptedManifest=crypto.encrypt(signed.getBytes(StandardCharsets.US_ASCII),context,keys.recipient("recipient"),12*1024*1024).getBytes(StandardCharsets.US_ASCII);
            }else if(kind==Kind.INVALID_SIGNATURE) {
                String[] parts=signed.split("\\.",-1);assertEquals(3,parts.length);parts[2]=flip(parts[2],384);String broken=String.join(".",parts);
                assertThrows(IOException.class,()->crypto.verify(broken,archive.packageId(),keys));
                encryptedManifest=crypto.encrypt(broken.getBytes(StandardCharsets.US_ASCII),context,keys.recipient("recipient"),12*1024*1024).getBytes(StandardCharsets.US_ASCII);
                assertEquals(broken,new String(crypto.decrypt(new String(encryptedManifest,StandardCharsets.US_ASCII),context,keys,12*1024*1024),StandardCharsets.US_ASCII));
            }
            try(var writer=FramedArchive.create(output,archive.packageId())){if(kind!=Kind.MISSING_CHUNK)writer.chunk(chunk);writer.finish(encryptedManifest);}
        }
    }
    private static String flip(String value,int expectedBytes){byte[] bytes=Base64.getUrlDecoder().decode(value);assertEquals(expectedBytes,bytes.length);bytes[0]^=1;return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
    /**
     * Şifreli parça, imza, üye eksikliği ve fiziksel dosya kesilmesini birbirinden ayırır.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    public enum Kind {CORRUPT_AUTH_TAG,INVALID_SIGNATURE,MISSING_CHUNK,TRUNCATED}
}
