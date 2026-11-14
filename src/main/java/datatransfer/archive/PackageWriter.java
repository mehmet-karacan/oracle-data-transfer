package datatransfer.archive;

import datatransfer.selection.SelectionResult;
import datatransfer.codec.PayloadEncoder;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.io.IOException;
import java.sql.SQLException;

/**
 * Aynı SCN seçimini şifreli parçalara yazar ve yalnız tamamlanmış imzalı paketi yayınlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class PackageWriter {
    /** Kaynak seçimini tüketir. Var olan hedef dosyayı değiştirmez ve açık veri dosyası oluşturmaz. */
    public PackageDescriptor write(SelectionResult selection,RecipientKey recipient,SigningKey signer,Path output)throws IOException,SQLException {
        Objects.requireNonNull(selection);Objects.requireNonNull(recipient);Objects.requireNonNull(signer);Objects.requireNonNull(output);
        if(recipient.key().getModulus().equals(signer.key().getModulus()))throw new IllegalArgumentException("Alıcı ve gönderen için ayrı RSA anahtarları gereklidir.");
        Path target=output.toAbsolutePath().normalize();if(Files.exists(target,LinkOption.NOFOLLOW_LINKS))throw invalid();
        var id=UUID.randomUUID();Path partial=target.resolveSibling("."+target.getFileName()+"."+id+".partial");boolean created=false;
        var profile=selection.profile();var metadata=selection.metadata();long scn=selection.scn();
        try {
            datatransfer.codec.PayloadSummary summary;
            try(var archive=FramedArchive.create(partial,id)) {
                created=true;var payload=new EncryptedPayloadWriter(archive,id,recipient,profile);summary=new PayloadEncoder().encode(selection,payload,payload);
                var chunks=payload.finish(summary);
                var manifest=new PackageManifest(1,id,profile,metadata.identity(),scn,new ArrayList<>(metadata.tables().values()),new ArrayList<>(metadata.sequences().values()),chunks,payload.tableCounts(),summary.rowCount(),summary.byteCount());
                var crypto=new JoseCodec();String signed=crypto.sign(new ManifestCodec().encode(manifest),id,signer);
                archive.finish(crypto.encrypt(signed.getBytes(StandardCharsets.US_ASCII),new CryptoContext(id,-1,"MANIFEST"),recipient,12*1024*1024).getBytes(StandardCharsets.US_ASCII));
            }
            String hash=PackageDigests.sha256(partial);long size=Files.size(partial);Files.move(partial,target);
            return new PackageDescriptor(id,target,hash,summary.rowCount(),summary.byteCount(),size);
        } catch(SQLException error){throw new SQLException("Kaynak seçimi şifreli pakete aktarılamadı.",error.getSQLState(),error.getErrorCode());}
        catch(IOException error){throw invalid();}
        finally{if(created)Files.deleteIfExists(partial);}
    }
    private IOException invalid(){return new IOException("Şifreli paket yayınlanamadı. Hedef dosya veya yazım koşulları geçersiz.");}
}
