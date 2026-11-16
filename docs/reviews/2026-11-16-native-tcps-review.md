# Oracle Data Transfer native TCPS kod incelemesi

Author: Mehmet KARACAN
Date: 2026-11-16

Bu kayıt JDBC ve native özel güven yolunun tamamlanmış kaynak görüntüsüne yapılan bağımsız incelemeyi belgeler. İnceleyen geçmiş konuşmayı almadan kaynak, iki TCPS planı, ilgili testler ve hedefli koşum kaydını okudu. Dosya veya Git durumu değiştirmedi. Maven, Oracle veya native süreç başlatmadı ve sır dosyalarını okumadı.

## Kaynak görüntüsü

HEAD 43bb8cf4cf58507784c4c978140d872a5ec19409 üzerindeki commit edilmemiş kapsam sekiz dosyadır. POM, ConnectionProfile, TlsProfile, OperatorConfigLoader, TransferCommands, OracleConnector, OracleTlsContext ve SqlClientChannel incelendi. Sıralı dosya yolu, boşluk, küçük harfli SHA-256 ve LF biçimindeki envanterin SHA-256 değeri dede8860864bbcf897e8b9bcf8a1d0dd7481977a2e2b8e571fc397653555fa3b oldu. Yerel envanter `.local/native-tcps-review-source-files.txt` içindedir. İnceleyen sekiz özetin kaynaklarla eşleştiğini doğruladı.

## Sonuç

Doğrulanmış üretim kusuru bildirilmedi. Kapsama özgü kaynak incelemesi geçti. Bu sonuç son özellik veya sürüm kabulü değildir.

İnceleyen kapalı JSON alanlarını, TCP ile özel TLS reddini, 16 MiB ve 256 sertifika sınırını, özel anahtar ve boş depo reddini, sır temizliğini ve bağlantıya özel SSLContext kullanımını doğruladı. Native wallet yalnız seçilen farklı sertifikaları içerir. SSO bağımsız KeyStore ile okundu. Boşluk ve Türkçe çalışma yolunda gerçek istemci testi vardır. Native apply depo doğrulamasını anahtarlar, workspace ve ID tahsisinden önce yapar. Kanal wallet'ı DB parolasından önce hazırlar. TCP ağ şifrelemesi zorunlu kalır. TCPS sunucu DN eşlemesini korur. PKI bağımlılığı ve taşınabilir paket lisans kontrolü kaynakta bulunur.

İncelenen hedefli kayıt 28 birim ve 4 gerçek native testinin hatasız sonucunu içerir. İki istemci ve iki depo türünde doğru ve yanlış güven ayrılmıştır. Yerel sunucu Oracle protokolü uygulamaz.

## İncelemenin dışında bırakılan davranışlar ve kararlar

| Davranış | Yürütme kararı |
| --- | --- |
| Tam native regresyon | İnceleme sırasında 256 birim testi geçmişti ve entegrasyon sürüyordu. Sonuç ayrıca kaydedilecek |
| Yeni ortak okuyucunun tam Oracle regresyonu | Önceki JDBC koşumu yeni native kaynak için son kabul sayılmaz. Yeni geniş koşum gerekir |
| Gerçek Oracle TCPS ve yanlış sunucu kimliği | DBA uç noktası bekler. Yerel TLS kontrolü bu kabulün yerine geçmez |
| Karşılıklı TLS ve CREATE yetkisiz hesap | mTLS desteği tamamlanmadı. Ayrı düşük yetki hesabı DBA hazırlığı bekler |
| Hacim ve yeni son paket | İlgili kabul kapıları açık kalır |
| Her geçerli X509 sertifikasının wallet dönüşümü | Okuyucudan geçen ve dönüşümde reddedilen somut örnek bulunmadı. Kapsanan RSA sertifikaları için kanıt vardır. Evrensel dönüşüm güvencesi verilmez |
| Her wallet yazma veya istemci başlangıç hatasında ID tüketiminin engellenmesi | Mevcut native yaşam döngüsünde bu işlemler tahsisten sonra olabilir. Sequence boşluğu oluşabilir. Hata başarıya çevrilmez ve otomatik tekrar yapılmaz. Bu sözleşmede doğrulanmış kusur sayılmadı |

İnceleyen operatör rehberindeki eski native ret cümlesini ayrıca bildirdi. Bu yalnız belge tutarsızlığıydı ve üretim bulgusu olarak sınıflanmadı. Rehber yeni wallet yoluna göre düzeltildi. Önceki JDBC incelemesi kendi tarihsel kaynak görüntüsünü korur.
