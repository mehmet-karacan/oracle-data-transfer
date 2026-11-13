package datatransfer.codec;

import datatransfer.model.OracleType;
import java.io.*;

/**
 * LOB içeriğini tamamlanana kadar yayımlamayan akış deposunun yazma sözleşmesini tanımlar.
 * Ürün deposu şifreli parçalara yazmalıdır. Kodlayıcı açık geçici dosya oluşturmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@FunctionalInterface
public interface LobSink {
    /** Bir LOB yazımı başlatır. Başarısız yazım close ile iptal edilmelidir. */
    LobWrite begin(OracleType type) throws IOException;
}
