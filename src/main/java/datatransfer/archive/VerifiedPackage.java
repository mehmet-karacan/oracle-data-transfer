package datatransfer.archive;

import datatransfer.model.*;
import datatransfer.codec.*;
import java.io.*;
import java.sql.SQLException;
import java.util.*;

/**
 * Tümü doğrulanmış Oracle Data Transfer paketinde kayıt ve LOB okumalarını tekrar bütünlük kontrolüyle sunar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class VerifiedPackage implements LobSource,AutoCloseable {
    private final PackageManifest manifest;private final PackagePayload payload;private final String hash;
    private final Map<SourceRowId,RowLocation> rows;private final Map<String,LobEntry> lobs;
    VerifiedPackage(PackageManifest manifest,PackagePayload payload,String hash,Map<SourceRowId,RowLocation> rows,Map<String,LobEntry> lobs){
        this.manifest=manifest;this.payload=payload;this.hash=hash;this.rows=new LinkedHashMap<>(rows);this.lobs=new HashMap<>(lobs);
    }
    /** Doğrulanmış profil, kaynak şema ve parça tanımlarını verir. */
    public PackageManifest manifest(){requireState();return manifest;}
    /** Şifreli dosyanın doğrulama anındaki SHA-256 özetini verir. */
    public String sha256(){requireState();return hash;}
    /** Paket sırasını koruyan kaynak kimliklerini verir. */
    public Set<SourceRowId> rowIds(){requireState();return Collections.unmodifiableSet(new LinkedHashSet<>(rows.keySet()));}
    /** Bütün kayıtları sınırlı parça belleğiyle dolaşır. */
    public void forEachRow(RowVisitor visitor)throws IOException,SQLException {
        Objects.requireNonNull(visitor);verifyUnchanged();var codec=new RowJsonCodec();
        for(var chunk:manifest.chunks())if(chunk.kind().equals("ROWS")) {
            var input=new ByteArrayInputStream(payload.chunk(chunk));Optional<RowEnvelope> row;
            while((row=codec.readNext(input,manifest.profile().limits().maxRowBytes())).isPresent()){payload.check();visitor.accept(row.get());}
        }
        payload.check();
    }
    /** Kaynak kimliğinin satırını ilgili şifreli parçayı tekrar doğrulayarak okur. */
    public RowEnvelope readRow(SourceRowId id)throws IOException {
        payload.check();var location=rows.get(id);if(location==null)throw PackagePayload.invalid();
        byte[] bytes=payload.chunk(manifest.chunks().get(location.chunk()));var input=new ByteArrayInputStream(bytes,location.offset(),location.length());
        var row=new RowJsonCodec().readNext(input,manifest.profile().limits().maxRowBytes()).orElseThrow(PackagePayload::invalid);
        if(!row.id().equals(id)||input.available()!=0)throw PackagePayload.invalid();return row;
    }
    /** Yalnız doğrulanmış referansla LOB akışı açar. Paket ve anahtar sağlayıcı açık kalmalıdır. */
    @Override public InputStream open(LobReference reference)throws IOException {
        payload.check();var entry=reference==null?null:lobs.get(reference.id());if(entry==null||!entry.reference().equals(reference))throw PackagePayload.invalid();return payload.lob(entry.chunks());
    }
    /** Yeni önizleme veya uygulama öncesinde bütün dosya özetini tekrar karşılaştırır. */
    public void verifyUnchanged()throws IOException{if(!payload.fileHash().equals(hash)){close();throw PackagePayload.invalid();}}
    /** Açık LOB akışlarını da geçersiz kılar. Anahtar sağlayıcıyı kapatmaz. */
    @Override public void close()throws IOException{rows.clear();lobs.clear();payload.close();}
    private void requireState(){if(!payload.isOpen())throw new IllegalStateException("Doğrulanmış paket kapalı veya geçersiz.");}
    /**
     * Doğrulanan satırın açılmış parça içindeki bayt aralığını tutar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record RowLocation(int chunk,int offset,int length){}
    /**
     * Doğrulanmış LOB referansını imzalı parça sırasına bağlar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record LobEntry(LobReference reference,List<ChunkDescriptor> chunks){LobEntry{chunks=List.copyOf(chunks);}}
    /**
     * Doğrulanmış kaydı tüketen işleme SQL veya dosya hatasını koruyarak aktarır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    @FunctionalInterface public interface RowVisitor {/** Tek kaydı işler. */ void accept(RowEnvelope row)throws IOException,SQLException;}
}
