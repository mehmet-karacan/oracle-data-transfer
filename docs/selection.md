# Tutarlı kayıt ve ilişki seçimi

Author: Mehmet KARACAN
Date: 2026-11-14

Oracle Data Transfer seçim modülü, profil filtrelerinden başlayan kayıtları ve açık ilişki yollarını aynı kaynak SCN üzerinden toplar. Sonuçta kayıt kimlikleri, ilişki dolaşımı için gerekli kolonlar ve yol sayımları tutulur. Payload ve LOB kodlama ayrı geliştirme maddesidir.

## Kullanım

```java
var metadata = new OracleMetadataReader().inspect(sourceSession, profile);
try (var selection = new SelectionPlanner().select(sourceSession, profile, metadata)) {
    long scn = selection.scn();
    for (var id : selection.rows().keySet()) {
        // Yalnız bu kaydın profilinde included olan kolonları okuyun.
        selection.readRow(id, id.key().columns(), row -> {
            // ResultSet yalnız bu callback içinde geçerlidir.
        });
    }
}
```

Metadata SOURCE tarafına ait olmalıdır. Statik profil ve canlı capability hataları seçimi durdurur. Seçim başında ve sonunda oturum kimliği ve tablo metadata bilgisi yeniden karşılaştırılır. Kaynak oturumu çağıran kod yönetir. SelectionResult kapatılması paylaşılan JDBC bağlantısını kapatmaz.

## Kapsam ve tekilleştirme

Her root kendi filtrelerini ve relationPaths listesini taşır. Örneğin `order-customer` ile müşteriye gitmek, `customer-orders` ilişkisi profilde tanımlı olsa bile bu ilişkiyi yürütmez. İkinci başlangıcın yolları ilk başlangıcın ulaştığı kayıtlara kendiliğinden uygulanmaz.

Global sonuç kaynak veritabanı kimliği, owner, tablo ve tipli anahtar tuple'ı üzerinden tekilleştirilir. Her yolun ilerleyen kayıt kümesi ayrıdır. Böylece ortak bir parent daha önce alınmış olsa da başka bir yol onun üzerinden devam edebilir. Döngü ancak açık yolun sonuna kadar yürütülür. Yol uzunluğu en fazla 32 adımdır. Bir adımda aynı ilişki tuple'ı için yinelenen sorgu yapılmaz.

Nullable FK tuple'ının herhangi bir kolonu NULL ise parent araması yapılmaz. Dolu child tuple için tek parent bulunmalıdır. Eksik veya belirsiz parent durumunda kısmi seçim başarılı sayılmaz. Parent'tan child'a giderken sıfır sonuç geçerlidir.

İlişkide `kind` alanı yoksa FOREIGN_KEY kabul edilir ve gerçek FK doğrulanır. `kind: LOGICAL` açık iş ilişkisi belirtir. Parent kolonları yine etkin ve doğrulanmış, NOT NULL bir PK veya unique constraint olmalıdır. Benzer kolon adlarından ilişki üretilmez. Bu mantıksal ilişkiler de maskeleme ve dışlama korumasına dahildir.

## Tutarlılık ve sınırlar

SCN bir kez `DBMS_FLASHBACK.GET_SYSTEM_CHANGE_NUMBER` ile alınır. Bütün seçim ve sonraki payload sorgularında `AS OF SCN ?` bind parametresi olarak kullanılır. Filtre değerleri de bind parametreleridir. Kullanıcı SQL'i çalıştırılmaz.

Flashback yetkisi veya UNDO geçmişi yetersizse ya da nesne değişimi eski görüntüyü geçersiz kılmışsa okuma durur. Güncel veriye dönüş veya yeni SCN ile otomatik devam yoktur. Payload okuma hatası SelectionResult nesnesini geçersiz kılar. Callback'in daha önce aldığı kısmi içerik paket olarak yayımlanmamalıdır.

Toplam tekil kayıt sayısı profile.limits.maxRows ile sınırlıdır. Bellekte tutulan anahtar ve dolaşım projeksiyonlarının JSON boyutu satır ve toplam bayt sınırlarından geçirilir. `retainedBytes` bu projeksiyonların hesabıdır, JVM bellek ölçümü veya tam payload boyutu değildir. LOB ve tam payload boyut kontrolleri kodlayıcı aşamasında ayrıca uygulanacaktır.

Mevcut dolaşım her farklı ilişki tuple'ını ayrı bind sorgusuyla okur. Sorgu zaman aşımı 30 saniyedir. 100.000 kayıt ürün üst sınırıdır, ölçülmüş performans garantisi değildir. Yüksek hacimli kabul ölçümü son ürün maddesinde yapılacaktır.

Kaynak hesabı ilgili tablolarda SELECT ve gereken FLASHBACK erişimine, SCN almak için DBMS_FLASHBACK kullanım iznine sahip olmalıdır. Ürün CREATE, ALTER veya DROP çalıştırmaz. Test fixture hazırlığı yeni nesneler oluşturur. Yeni fixture tablosunun flashback sorgusuna hazır olması seçim SCN'si alınmadan önce sınırlı süre beklenir.

## Test kapsamı

Canlı Oracle testleri iki siparişi, ortak müşteri ve ürünü, seçilmeyen üçüncü siparişi, farklı root izinlerini, birleşik unique referansını, kısmi NULL FK'yi, tırnaklı nesne adlarını ve nanosaniyeli timestamp anahtarını kapsar. Parent kaydı sorgular arasında gerçekten değiştirilerek tek SCN davranışı doğrulanır.

UNDO yetersizliği testi, gerçek kök sorgusundan sonra JDBC sınırında ORA-01555 enjekte eder. Bu test hata yayılımını ve otomatik tekrar yapılmamasını kanıtlar. Test veritabanının UNDO alanı tüketilmez. DDL ile geçersiz hale gelen görüntü ise gerçek izole tabloda sınanır.

Kaynak: [Oracle 19c Flashback kullanımı](https://docs.oracle.com/en/database/oracle/oracle-database/19/adfns/flashback.html).
