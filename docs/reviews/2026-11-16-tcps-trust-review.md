# Oracle Data Transfer özel TCPS güveni kod incelemesi

Author: Mehmet KARACAN
Date: 2026-11-16

Bu kayıt JDBC özel güven deposu aşamasının ayrı ve geçmiş konuşmayı taşımayan incelemesini belgeler. İnceleyen yalnız kaynak, plan ve mevcut hedefli test kayıtlarını okudu. Dosya, Git, Maven, native istemci veya Oracle üzerinde değişiklik ve test çalıştırmadı.

## Kaynak görüntüsü ve kapsam

İnceleme 43bb8cf4cf58507784c4c978140d872a5ec19409 HEAD üzerindeki commit edilmemiş çalışma ağacına aittir. Kapsam yedi üretim dosyasıdır: ConnectionProfile, TlsProfile, OracleConnector, OracleTlsContext, OperatorConfigLoader, TransferCommands ve SqlClientChannel. Operatör ve gerçek yerel TLS testleri de okundu.

Bu yedi dosyanın sıralı göreli yol, bir boşluk, küçük harfli dosya SHA-256 ve LF satır sonundan oluşan envanterinin SHA-256 değeri 325a6f7198acb4412d3d7eb19b80ced365ed3d14f05c5a6c432fde6325147fba oldu. Dosya listesi .local/tcps-review-source-files.txt içindedir. Başka üretim değişikliği bu kayda kendiliğinden dahil olmaz.

## Sonuç

Doğrulanmış Critical, Important veya Minor bulgu bildirilmedi. İnceleyen bağlantıya özel güven, sınırlı dosya okuma, yalnız sertifika girdisi, boş ve özel anahtarlı depo reddi, sır dizilerinin finally temizliği, sunucu kimliği eşlemesinin açık kalması ve iki native erken engeli doğruladı. Eski JSON'da TLS alanının yokluğu korunurken açık null, bilinmeyen alan, yinelenen alan ve skaler tip dönüşümünün reddedildiği incelendi.

Okunan hedefli kayıtta 25 test geçti. Gerçek ojdbc istemcisi ile loopback SSL sunucusu doğru ve yanlış özel güveni ayırdı. Testler sıralı bağlantıların bağımsız güvenini, seçili genel SSL ayarlarının ve varsayılan SSLContext'in değişmemesini ve dönen sır dizilerinin temizliğini gösterdi. Dosya tamponunun temizliği doğrudan test gözlemi yerine kaynak incelemesiyle değerlendirildi.

## Sınırlar

Bu inceleme gerçek Oracle TCPS oturumu, Oracle sunucu kimliği doğrulamasının uçtan uca kabulü, karşılıklı TLS veya native wallet davranışını onaylamaz. Yerel TLS sunucusu Oracle protokolü uygulamaz. Başka hesapla CREATE yetkisiz aktarım, hacim ve bütün ürünün son artifact kabulü ayrıca açıktır.

İnceleyen hostname uyuşmazlığı, 257 sertifika girdisi, eşzamanlı bağlantılar, ek nested JSON çeşitleri ve doğrudan native kanal çağrısı için ek kapsamın yararlı olabileceğini belirtti. Bunlar doğrulanmış kusur olarak sınıflanmadı. İnceleme tamamlandıktan sonra yalnız test kaynaklarına 256/257 girdi sınırı ve teslim edilen TCPS örneğini okuma kontrolleri eklendi. Bu yeni testlerin sonuçları ilerleme kaydında ayrıca izlenecektir.

Aşama 1 kendi belirtilen kapsamıyla tutarlıdır. Bu sonuç bütün geliştirme dalının merge veya sürüm adayı onayı değildir.
