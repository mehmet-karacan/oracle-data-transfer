# Aktarım profili v1

Author: Mehmet KARACAN
Date: 2026-11-14

Oracle Data Transfer profil okuyucusu UTF-8 JSON dosyasını önce yerel JSON Schema ile, sonra tablo ve ilişki kurallarıyla doğrular. Bu belge statik profil sözleşmesini açıklar. Canlı veritabanı kontrolü [metadata rehberinde](oracle-metadata.md) anlatılır.

| Alan | Anlamı |
| --- | --- |
| profileVersion | Desteklenen değer 1 |
| name | Profilin kısa ve benzersiz çalışma adı |
| tables | Kaynak tablo, hedef tablo, kolonlar, kayıt anahtarı, eşleştirme kolonları ve ID stratejisi |
| roots | Başlangıç tablosu, birlikte AND olarak uygulanan filtreler ve takip edilecek ilişki yolları |
| relations | Adlandırılmış ve yönü belirtilmiş tablo ilişkileri |
| limits | Kayıt ve açılmış boyut limitleri. Alan yoksa ilk sürüm sınırları kullanılır |

Dosya en fazla 1 MiB olabilir. Yinelenen JSON alanları, bilinmeyen alanlar, ham SQL, yanlış tipler ve ikinci JSON belgesi reddedilir. Alan değerleri hata mesajına kopyalanmaz.

Tablo, owner ve kolon adları Oracle sözlüğündeki biçimiyle yazılır. Normal adlar genellikle büyük harflidir. Tırnaklı nesnelerde büyük küçük harf ve boşluklar korunur. Örneğin `Mixed Value` kolonunu profil içinde dış SQL tırnakları olmadan yazın. Adlar UTF-8 olarak en fazla 128 bayttır. Çift tırnak ve denetim karakterleri reddedilir. SQL üretimi geçerli adları kendisi tırnaklar, değerler bind parametresidir.

Tablo anahtarı PRIMARY_KEY veya UNIQUE olabilir. Anahtar kolonlarının profilde mevcut ve NOT NULL olarak beyan edilmiş olması gerekir. Canlı metadata kontrolü sıralı anahtar kolonlarını, gerçek NOT NULL bilgisini ve etkin, doğrulanmış constraint karşılığını denetler. Unique kolon beyanları ve matchColumns da gerçek anahtarla karşılaştırılır. Yalnız profil beyanına güvenerek DML üretilmez.

Anahtar, eşleştirme, unique ve ilişki kolonları dışlanamaz veya maskelenemez. Diğer kolonlarda `masked: true` ve isteğe bağlı tipli `maskValue` kullanılır. Örneğin `"maskValue": {"type": "VARCHAR2", "value": "hidden"}` sabit metin üretir. Sabit yoksa NULL kullanılır. NOT NULL kolon için dolu sabit zorunludur. Sabitin tipi kolon tipiyle aynı olmalıdır. Maskeleme açık değilken sabit tanımlanamaz. LOB için yalnız NULL maskelemesi desteklenir. Kodlama ve maskeleme davranışı [payload rehberinde](payload-format.md) açıklanır.

Filtre işlemleri EQ, NE, GT, GE, LT, LE, IN, IS_NULL ve IS_NOT_NULL ile sınırlıdır. IN en fazla 1.000 dolu değer alır. NULL işlemleri değer almaz. Diğer işlemler tam bir değer alır. Values içindeki tip kolon tipiyle aynı olmalıdır. NUMBER değerleri ondalık metindir, kayan noktalı sayıya çevrilmez. Örneğin 1 ve 1.00 aynı sayısal anahtar kabul edilir. Boş Oracle metni ve boş RAW NULL olarak ele alındığından filtrede IS_NULL kullanılmalıdır.

İlişkilerde isteğe bağlı kind alanı FOREIGN_KEY veya LOGICAL olabilir. Alan yoksa gerçek FK doğrulaması yapılır. LOGICAL yalnız açıkça tanımlanan iş ilişkisini izler ve parent tarafında etkin, doğrulanmış, NOT NULL bir anahtar gerektirir. Seçim yolları ve SCN davranışı [seçim rehberinde](selection.md) açıklanır.

DATE ve TIMESTAMP değerlerinin eşdeğer yazılışları aynı anahtar değerine dönüşür. Saat dilimli değerler aynı UTC anını gösteriyorsa eşit karşılaştırılır ve özgün offset bilgisi korunur. Bu değer eşitliği desteği, Oracle'ın izin vermediği bir kolon tipini PK veya unique anahtar olarak kullanma yetkisi sağlamaz. Gerçek anahtar uygunluğu metadata aşamasında doğrulanır.

Filtreler izinli işlemlerden SQL'e çevrilir ve değerleri bind parametreleriyle verilir. SQL ifadesine benzeyen metin bir VARCHAR2 bind değeri olarak bulunabilir, kod olarak çalıştırılmaz. Kök seçiminin filtresiz olması reddedilir.

İlişki yolları isim listeleridir. Her yol başlangıç tablosundan başlayıp bir önceki ilişkinin ulaştığı tablodan devam etmelidir. Birleşik kolon sayıları eşleşir ve kolon tipleri uyumlu olmalıdır. Yol uzunluğu en fazla 32'dir. Profilde bulunmayan tablo, kolon veya ilişki adı reddedilir.

SEQUENCE stratejisi mevcut sequence adını gerektirir. PRESERVE, IDENTITY_OR_TRIGGER ve COMPOSITE stratejileri de sözleşmede yer alır. Gerçek ID üretimi ve FK dönüşümü sonraki aşamalardadır.

| Limit | En yüksek değer |
| --- | --- |
| maxRows | 100.000 |
| maxUncompressedBytes | 1.073.741.824 bayt |
| maxRowBytes | 1.048.576 bayt |
| maxLobBytes | 67.108.864 bayt |
| chunkBytes | 4.194.304 bayt |

Pozitif daha düşük sınırlar seçilebilir. Satır sınırı parça sınırını, parça ve LOB sınırları toplam sınırı aşamaz. Daha yüksek değerler mevcut sürümde reddedilir.

Şema [profile-v1.json](../src/main/resources/schema/profile-v1.json) dosyasındadır. JSON Schema üretim kodunun davranış testleriyle birlikte tutulur. Sır içeren bağlantı ayarları bu sözleşmeye dahil değildir.
