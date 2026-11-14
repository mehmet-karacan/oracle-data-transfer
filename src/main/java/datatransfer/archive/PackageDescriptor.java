package datatransfer.archive;

import java.nio.file.Path;
import java.util.UUID;

/**
 * Tam yayınlanan Oracle Data Transfer paketinin kimliğini, dosya özetini ve toplamlarını verir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record PackageDescriptor(UUID packageId,Path path,String sha256,long rowCount,long payloadBytes,long fileBytes){}
