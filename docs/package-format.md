# Şifreli paket sözleşmesi

Author: Mehmet KARACAN
Date: 2026-11-14

Oracle Data Transfer şifreli paketinin güven sınırlarını ve uygulama durumunu açıklar. JOSE koruması, PKCS12 anahtar okuyucusu, manifest doğrulaması, kapsayıcı yazma ve doğrulanmış kayıt okuyucusu uygulanmıştır. Gerçek Oracle seçimi maskeli kayıtlar ve çok parçalı LOB içerikleriyle dışa aktarılıp geri okunmuştur. Hedef karşılaştırması, yükleme ve operatör CLI akışı sonraki maddelerdir.

## JOSE koruması

Nimbus JOSE+JWT 10.10 kullanılır. JWE algoritması RSA-OAEP-256, içerik şifrelemesi A256GCM, manifest imzası PS256 ve RSA anahtarı 3072 bittir. Her şifreleme yeni AES anahtarı ve IV üretir. Parçaların gerçek AES anahtarları testte RSA ile açılarak farklı oldukları doğrulanır. IV 12 bayt ve GCM etiketi 16 bayttır.

JWE korunan başlığı yalnız `alg`, `enc`, `typ`, `kid`, `v`, `pid`, `seq`, `kind` ve `compression` alanlarını kabul eder. `typ` ODTP, `v` 1, `compression` DEF olur. `kind` ROWS, LOB veya MANIFEST olabilir. Manifest sırası -1, veri parçası sırası 0'dan başlayan global indekstir. Başlık tablo veya kişi bilgisi içermez. Bilinmeyen alanlar, yinelenen alanlar, başka algoritmalar ve kanonik olmayan Base64URL reddedilir. Paketten gelen JWK veya anahtar URL'si kullanılmaz.

Sıkıştırma RFC 1951 raw DEFLATE akışıdır. JOSE `zip` alanı kullanılmaz. `compression` alanı GCM korumasındadır. Bu seçim, kütüphanenin otomatik açma işlemi yerine GCM doğrulamasından sonra uygulamanın bayt sınırını uygulamasını sağlar. Kesik DEFLATE akışı, akış sonundaki fazla veri ve açılmış boyut aşımı reddedilir.

Manifestin tam JSON baytları PS256 ile imzalanır. JWS başlığı `alg`, `typ`, `kid`, `v` ve `pid` alanlarıyla sınırlıdır. `typ` ODTP-MANIFEST olur. JWS daha sonra alıcı için JWE ile şifrelenir. JSON manifest üst sınırı 8 MiB, imzalı manifestin JWE öncesi üst sınırı 12 MiB'dir. Veri parçasının açılmış boyutu en fazla 4 MiB'dir.

## Anahtar deposu

PKCS12 alias kuralları şunlardır:

| Alias | Rol |
| --- | --- |
| recipient.<id> | Güvenilmiş alıcının açık sertifikası. Özel anahtar varsa yerel çözme için de kullanılır |
| signing.<id> | Yerel imzalayıcının özel anahtarı ve sertifikası |
| trusted.<id> | Açıkça güvenilmiş gönderenin yalnız açık sertifikası |

Kimlikler küçük harf, rakam, alt çizgi ve kısa çizgi içerir, en fazla 128 karakterdir. Bilinmeyen alias rolleri, özel anahtarsız signing girdisi, özel anahtar içeren trusted girdisi ve eşleşmeyen RSA anahtar çifti reddedilir. Signing sertifikası otomatik trusted sayılmaz. Anahtar depo dosyası en fazla 16 MiB ve 256 girdidir.

Parola komut satırına veya loga yazılmaz. API parola dizisinin kopyasını kullanıp temizler. Çağıran özgün dizisini temizlemelidir. Depo kapatıldığında anahtar referansları bırakılır. JVM belleğinin bütünüyle sıfırlanması garanti edilmez. Sertifika burada yerel açık anahtar kabıdır. Dış bir sertifika zincirine otomatik güven verilmez. Eski paketlerin açılabilmesi için eski anahtar kimliklerinin korunması gerekir. Oluşturma, parmak izi doğrulaması, yenileme ve kayıp davranışı [anahtar yönetimi rehberinde](operations/key-management.md) anlatılır.

## Manifest

Manifest sürümü, paket UUID'si, tam aktarım profili, kaynak kimliği, SCN, tablo ve sequence metadata bilgileri, tablo başına kayıt sayıları, global sıralı parça listesi ve toplam açılmış bayt sayısını içerir. Profil kendi JSON Schema ve semantik doğrulamasından geçer. Kaynak şema profilin tip, anahtar ve ilişki beyanlarıyla karşılaştırılır. Bu bilgiler hedefin canlı doğrulamasını değiştirmez.

Her parça global sıra, ROWS veya LOB türü, içerik kimliği, içerik içi parça sırası, açılmış bayt sayısı ve şifreli baytların SHA-256 özetini taşır. ROWS içerik kimliği `rows` olur. LOB kimlikleri yol taşımaz. Parça sıraları boşluksuzdur. Her LOB'un toplamı profil LOB sınırını aşamaz. Toplam kayıt ve baytlar profil sınırlarına uymalıdır. En fazla 8.191 veri parçası ve bir manifest bulunabilir.

## Kapsayıcı için uygulama kararı

`.odtp` dosyası sabit boyutlu başlık ve uzunluk önekli şifreli çerçeveler kullanır. Dosya veya dizin yolları içermez. Bu nedenle disk üzerinde arşiv açma işlemi gerekmez. Kriptografik içerik standart JWE ve JWS olarak kalır. Tasarımdaki ZIP koşulu bu kapsayıcıya uygulanmaz.

Yerleşim 8 bayt `ODTP0001`, 16 bayt UUID, sıralı veri çerçeveleri, manifest çerçevesi ve 20 bayt footer'dır. Her çerçeve 4 bayt big-endian uzunluk ve ASCII compact JWE içerir. Footer 8 bayt `ODTPEND1`, 8 bayt manifest başlangıç konumu ve 4 bayt veri parçası sayısı içerir. Okuyucu bütün konumları, uzunlukları ve dosya sonunu karşılaştırır. Dosya en fazla 2 GiB, şifreli veri çerçevesi 6 MiB ve şifreli manifest çerçevesi 17 MiB olabilir. Eksik, fazla, yinelenen veya başka paketten alınmış çerçeveler reddedilir.

Tüm parçaların kriptografik ve yapısal doğrulaması, gerçek NDJSON kayıt sayısı, benzersiz anahtarlar ve bütün LOB referansları doğrulanmadan `VerifiedPackage` oluşturulmaz. Profil dışı kolon, yanlış kaynak kimliği, maskelenmemiş değer, sahipsiz LOB, yanlış içerik özeti veya hatalı UTF-8 paketi geçersiz kılar. İmzalı metadata bilgisine de sınırsız sayı ölçeği veya kolon uzunluğu izni verilmez.

`VerifiedPackage` kaynak kimliklerini parça ve bayt konumuna bağlayan bir indeks tutar. `readRow` ilgili şifreli parçayı yeniden açıp SHA-256 ve GCM kontrolü yapar. LOB akışı her yeni parçada aynı kontrolleri uygular. Dosya kimliği, uzunluğu veya değişiklik zamanı farklıysa tüm okuyucular geçersiz olur. Zaman damgası geri alınsa da değişen parça şifreli özetiyle reddedilir. `verifyUnchanged` bütün dosyanın hash'ini yeniden karşılaştırır. Her yeni önizleme ve uygulama aşamasının başında çağrılmalıdır. `forEachRow` bunu kendisi yapar. Paket kapatılınca önceden açılmış LOB akışları da kullanılamaz.

Yazıcı açık payload dosyası oluşturmaz. Yalnız şifreli `.partial` dosyası kullanır, kaynak metadata kontrolünden sonra imzalı ve şifreli manifesti tamamlar ve dosyayı hedef ada taşır. Mevcut hedef dosyayı değiştirmez. Hata sırasında kısmi dosyanın temizliği denenir. İşletim sistemi yazma veya silme hatasında kalabilen `.partial` dosyası tamamlanmış çıktı sayılmaz.

## Doğrulama kapsamı

Paket testleri yanlış alıcı ve imzacı, izin dışı ama kriptografik olarak geçerli algoritmalar, eksik/fazla/karışmış/yinelenen parça, kesik dosya, yanlış uzunluk, yinelenen kayıt, yanlış kaynak, maskelenmemiş LOB ve yol benzeri içerik kimliği durumlarını kapsar. SHA-256, GCM, tam manifest imzası ve sınırlı DEFLATE açma birlikte denetlenir. 4 MiB sıkıştırılamayan parça geri açılır ve 6 MiB şifreli çerçeve sınırına sığdığı doğrulanır.

Gerçek Oracle testi maskeli kayıt, çok parçalı BLOB/CLOB, NULL ve boş LOB dışa aktarımını doğrulanmış paket API'sinden geri okur. Satır sınırı nedeniyle başarısız olan dışa aktarım hedef dosya oluşturmaz. Anahtar yenileme testi eski private alias tutulduğunda eski paketin açıldığını, kaldırıldığında reddedildiğini gösterir. Paket doğrulayıcısı JDBC bağlantısı almaz. Hedef DML ile hata senaryolarının ortak kabulü yükleme motoru maddesinde yapılacaktır.

Kaynaklar: [Nimbus algoritma desteği](https://connect2id.com/products/nimbus-jose-jwt), [JCA desteği](https://connect2id.com/products/nimbus-jose-jwt/jca-algorithm-support), [resmî dağıtım kaynağı](https://connect2id.com/products/nimbus-jose-jwt/download). Maven Central sürüm metadata bilgisi ve OSV sorgusu 2026-11-14 tarihinde kontrol edildi. OSV bu sürüm için kayıtlı bulgu döndürmedi. Bu sonuç bağımsız güvenlik incelemesinin yerine geçmez.
