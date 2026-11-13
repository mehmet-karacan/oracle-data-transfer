# Oracle metadata keşfi

Author: Mehmet KARACAN
Date: 2026-11-14

Oracle Data Transfer metadata modülü, profilin nesne ve anahtar beyanlarını gerçek Oracle sözlük bilgileriyle karşılaştırır. İş kayıtlarını dışa aktarmaz veya hedefe yazmaz.

## Kullanım

```java
var connection = new ConnectionProfile(host, port, service, username, "oracle-test", OracleTransport.TCP);
var connector = new OracleConnector(credentialProvider);
try (var session = connector.open(connection)) {
    var reader = new OracleMetadataReader();
    var metadata = reader.inspect(session, profile, MetadataSide.SOURCE);
    var report = new OracleCapabilities().check(metadata, profile);
    // report.supported() false ise report.issues() içindeki engelleri gösterin.
}
```

CredentialProvider her çağrıda yeni bir parola karakter dizisi döndürür. Connector bu diziyi kullanım sonunda temizler. JDBC parola için String gerektirdiğinden JVM belleğinin tamamının silindiği iddia edilmez. Parola URL içine veya hata metnine konmaz. Bağlantı açıldıktan sonra autocommit kapalıdır. Oturum kapatılırken açık işlem rollback edilir.

TCP bağlantısı Oracle native AES256 şifrelemesini ve SHA256 bütünlük korumasını zorunlu ister. TCPS bağlantısı sunucu adı doğrulamasını açık tutar ve JVM güven deposunu kullanır. Native şifreleme, TLS sertifikasıyla sunucu kimliği doğrulamasının karşılığı değildir. TCPS seçeneği henüz canlı TLS uç noktasıyla kabul testinden geçirilmedi.

## Okunan bilgiler

| Bilgi | Kaynak ve davranış |
| --- | --- |
| Erişilebilir tablolar | ALL_TABLES, owner bind parametresi |
| Kolonlar | ALL_TAB_COLS, tip, uzunluk, precision, scale, NULL, default, collation, sanal ve görünmez kolonlar |
| Anahtar ve ilişkiler | ALL_CONSTRAINTS ve ALL_CONS_COLUMNS, birleşik kolonların POSITION sırası |
| Gelen ilişkiler | Parent tabloya PK veya unique constraint üzerinden bağlanan görünür FK kayıtları |
| Identity | ALL_TAB_IDENTITY_COLS, üretim türü ve dahili sequence adı |
| Sequence | ALL_SEQUENCES, NEXTVAL ve CURRVAL çağrılmaz |
| İndeks | ALL_INDEXES ve ALL_IND_COLUMNS, unique ve fonksiyon tabanlı indeks bilgisi |
| Trigger | ALL_TRIGGERS ve ALL_TRIGGER_COLS, gövde hash'i ve yazılan kolonlar |
| Erişim politikası | ALL_POLICIES, etkin politika varsa ayrı inceleme engeli |
| Oturum kimliği | Gerçek servis, veritabanı, PDB, kullanıcı, current schema ve sürüm |

Sözlük görünürlüğü oturumun erişimine bağlıdır. Görünmeyen nesne için yokluk ve yetki eksikliği ayrımı kesin yapılmaz. Hedef taraması profile ait target adlarını kullanır. Synonym ve view çözümleme bu sürümde yoktur. Metadata kendi başına aynı SCN garantisi vermez. Yükleme öncesi metadata yeniden doğrulaması aktarım yürütücüsünün sorumluluğudur.

## Engeller

Geçersiz profil sorgu çalıştırılmadan reddedilir. Eksik tablo veya kolon, farklı tip ve NULL beyanı, yanlış anahtar sırası, doğrulanmamış constraint ve gerçek FK ile uyuşmayan ilişki hata verir. Gerçek PK, unique ve FK kolonları profilden çıkarılamaz veya maskelenemez.

Hedefte sanal kolon yazımı, zorunlu kolonun eksikliği, fonksiyon tabanlı unique indeks ve incelenmemiş etkin trigger engellenir. Trigger incelemesi tam gövde hash'ine bağlıdır. Çağrılan paketler ve bağımsız yan etkiler de operatör tarafından incelenmelidir. Hash kabulü tek başına yan etkisizlik kanıtı değildir. ID değiştiren trigger veya identity varken PRESERVE stratejisi kabul edilmez.

## Doğrulama ve yetki matrisi

| Konu | Kanıt ve sınır |
| --- | --- |
| Oracle 19c, Java 21, ojdbc17 23.26.4.0.0 | Kullanıcının test servisinde canlı bağlantı ve metadata testleri |
| Ürün metadata sorguları | Gerçek JDBC bağlantısını saran test, SELECT dışındaki sorguyu reddeder |
| CREATE yetkisi olmayan gerçek hesap | Ayrı kısıtlı hesapla henüz test edilmedi. Son kabul maddesinde doğrulanmalı |
| Test fixture yetkileri | CREATE TABLE, CREATE SEQUENCE, CREATE TRIGGER ve kota gerekir. Bu gereksinim ürün hesabına ait değildir |
| Başka Oracle sürümleri | Henüz doğrulanmadığından capability engeli döner |
| TCPS | Yapılandırma desteklenir, canlı uç nokta kabul kanıtı yoktur |

Test komutu `./mvnw.cmd -Poracle-it verify` şeklindedir. Kimlik dosyası yoksa test başarısız olur, sessiz skip başarı sayılmaz. Fixture nesneleri rastgele ODT_TEST_ önekiyle oluşturulur ve yalnız başarılı oluşturma kaydı bulunan nesneler kaldırılır. Statik SQL fixture yerine Java fixture seçilmesinin nedeni paralel çalışmalarda isim çakışmasını ve başka çalışmanın nesnesini silmeyi önlemektir.

Kaynaklar: [Oracle nesne adları](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/Database-Object-Names-and-Qualifiers.html), [ALL_TAB_COLS](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_TAB_COLS.html), [ALL_POLICIES](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_POLICIES.html).
