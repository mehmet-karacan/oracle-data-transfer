# Oracle Data Transfer hedef önizlemesi

Author: Mehmet KARACAN
Date: 2026-11-14

Bu belge şifreli paketin hedefteki kayıtlarla nasıl karşılaştırıldığını açıklar. Önizleme iş verisi yazmaz ve operatör kararı yerine geçmez. Karar planı, ID eşlemesi ve transaction ile uygulama sonraki maddelerdir.

## Akış ve bağlayıcı bilgiler

`ConflictScanner.preview` yalnız bütünlüğü doğrulanmış `VerifiedPackage` kabul eder. Parametre olarak gelen profil, imzalı paketin profiliyle aynı olmalıdır. Paket içeriği başlangıçta ve tamamlanırken tekrar doğrulanır. Hedef kimliği, tablo metadata bilgileri ve sequence tanımları da önce ve sonra okunur. Değişiklik varsa kısmi önizleme verilmez.

`Preview` paket hash'i, profil hash'i, hedef metadata hash'i, servis/PDB/schema kimliği, hedef SCN, onaylanan trigger gövde hash'leri ve kayıt ön görüntülerini taşır. Metadata keşif saati hash'e girmez. Kayıt ön görüntüleri ve kolon farkları bellektedir. Bunların kalıcı şifreli günlüğe alınması uygulama ve kurtarma maddelerine aittir.

Hedef aday sorguları aynı SCN ile `AS OF SCN` kullanır. Önizleme satır kilidi tutmaz. Eski görüntü okunamazsa güncel veriye geçmez. Bu yol SELECT veya READ erişimine ek olarak ilgili nesnede FLASHBACK erişimi gerektirir. Nesne sahibi veya uygun sistem yetkisi olan hesap bu koşulu zaten sağlayabilir. Ürün yetki vermez ve FLASHBACK TABLE çalıştırmaz. SCN için DBMS_FLASHBACK erişimi de gereklidir. Ayrı düşük yetkili hesap kabulü henüz tamamlanmamıştır. Gereksinimin kaynağı [Oracle SELECT ön koşullarıdır](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/SELECT.html).

Kaynak satırları aynı tablo için en fazla 64 kayıtlık gruplarda değerlendirilir. Grubun tipli JSON boyutu dört MiB sınırında tutulur. Tek satır bundan büyükse kendi `maxRowBytes` sınırıyla tek başına işlenir. Bu sınır Java nesnelerinin bellek tüketimini ölçmez. Bütün çakışma kuralları aynı NOT NULL NUMBER PK kolonlarını kullanıyorsa, toplam anahtar bind sayısı 1000'i geçmeyen grup tek hedef sorgusuyla okunur. Birleşik anahtar karşılaştırmasını Oracle yapar. PK, unique indeks ve iş anahtarı kanıtları raporda ayrı tutulur. Ek unique kolonları, metin anahtarları ve diğer biçimler kayıt bazındaki karşılaştırma yolunu kullanır.

## Eşleşme durumları

| Durum | Anlamı | Karar akışına etkisi |
| --- | --- | --- |
| NONE | Hedefte sorgulanan anahtarlardan aday bulunmadı | Ekleme planı değerlendirilebilir. Son constraint kontrolünü ortadan kaldırmaz |
| UNVERIFIED | PK veya unique çakışması var, onaylı iş anahtarı eşleşmesi yok | Güncelleme veya mevcut kaydı yeniden kullanma otomatik açılmaz |
| VERIFIED | Onaylı iş anahtarı aynı tek hedefi gösteriyor | Kolon farklarıyla operatör kararına sunulur |
| AMBIGUOUS | Anahtarlar farklı hedefleri gösteriyor veya farklı kaynaklar aynı hedefe yöneliyor | Örtük birleştirme yapılmaz |

`matchColumns` açık iş kimliğidir. Etkin, doğrulanmış ve bütün kolonları NOT NULL olan gerçek PK veya unique constraint ile desteklenir. Bu alan boşsa PK eşitliği tek başına iş kimliği oluşturmaz. PK gerçekten iş kimliğiyse operatör `matchColumns` içinde bu kolonları açıkça tanımlayabilir.

PK, etkin unique constraint ve normal unique indeks adayları raporda ayrı kurallar olarak korunur. Aynı hedefe giden farklı kurallar belirsizlik değildir. Farklı hedeflere giden kurallar, aralarında iş anahtarı eşleşmesi olsa da belirsizliktir. Yeni ID seçimi diğer unique çakışmalarını rapordan kaldırmaz. Son ekleme uygunluğu karar ve eşleme aşamasında yeniden denetlenmelidir.

Örnek: Kaynak ID 10 ve CODE A iken hedef ID 10 kaydı CODE B taşıyorsa sonuç UNVERIFIED olur. Hedefte ayrıca ID 90 ve CODE A varsa iki farklı hedef nedeniyle AMBIGUOUS olur. Yalnız ID 90 ve CODE A bulunuyorsa, CODE onaylı iş anahtarı olduğunda sonuç VERIFIED olur.

## Oracle karşılaştırmaları ve veri farkları

Anahtar değerleri SQL metnine eklenmez, bind parametresi kullanılır. Owner, tablo ve kolon adları metadata ile doğrulanıp ayrı ayrı tırnaklanır. Birleşik anahtar sırası korunur. Unique tuple bütün alanları NULL olduğunda aday sorgusu atlanır. Kısmi NULL tuple için dolu alanlar eşitlikle, boş alanlar IS NULL ile sorgulanır. Bu davranış FK dolaşımındaki kısmi NULL kuralından farklıdır. [Oracle unique ve collation kuralları](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/constraint.html) karşılaştırma temelidir.

Kaynak değerleri hedef tipinin sayı, tarih, karakter kümesi ve uzunluk sınırlarıyla doğrulanır. Yuvarlama veya karakter kaybı kabul edilmez. CHAR ve NCHAR değerleri hedefte saklanacak dolguya dönüştürülür. Anahtar karşılaştırması kolonun constraint için geçerli collation kuralını kullanır. Oturumun NLS ayarı binary unique anahtarı farklı bir iş kaydıyla eşleştiremez.

Kolon farkları maskelenmiş paket değeri üzerinden hesaplanır. LOB içerikleri belleğe topluca alınmadan SHA-256, bayt uzunluğu ve metin karakter uzunluğuyla karşılaştırılır. Paket içindeki LOB referans kimliğinin farklı olması veri farkı sayılmaz. Hedef karakter kümesinde kayıpsız CLOB/NCLOB yazılabilirliği geçici locator üzerinden kontrol edilir ve locator serbest bırakılır. Bu kontrol iş tablosunda DML çalıştırmaz.

## Sınırlar ve rapor güvenliği

Hedef ön görüntüsünün tipli satır gösterimi `maxRowBytes` sınırına uymalıdır. Tekil hedef ön görüntülerinin sayısı `maxRows`, satır ve LOB içeriklerinin toplamı `maxUncompressedBytes`, her LOB `maxLobBytes` ile sınırlıdır. Kaynak paket limitleri ayrıca geçerlidir. Aynı hedefi bulan birden fazla kural aynı ön görüntüyü paylaşır. Bu sınırlar JVM bellek veya ölçülmüş kapasite sonucu değildir. Hacim kabulü son maddede yapılacaktır.

VPD görünürlüğü, incelenmemiş trigger, desteklenmeyen tip veya fonksiyon tabanlı unique indeks mevcut capability kontrolleriyle engellenir. Unique indeksin durumu VALID değilse aday sorgusu güvenilir sayılmaz. Partition durumu N/A olan indeksler için bu sürümde ayrı partition doğrulaması yoktur ve önizleme durur. Görünmeyen unique indeksler de okunur, varlıkları sessizce atlanmaz.

Genel rapor eşleşme durumu, neden, aday sayısı ve değişen kolon adlarını gösterebilir. `Preview`, `RowPreview`, `MatchResolution`, `MatchCandidate`, `TargetRowId` ve `ColumnDiff` metin gösterimleri veri değerlerini içermez. Anahtar veya ön görüntü haritaları doğrudan loglanmamalıdır. Ayrıntılar yetkili operatör oturumunda kullanılmalıdır. CLI raporu ve karar dosyası henüz bu maddenin çalışan çıktısı değildir.

## Test kapsamı

`MatchResolverTest` yanlış iş eşleştirmesi, farklı hedefler, aynı hedefe yönelen kaynaklar ve tutarsız ön görüntüleri sınar. `TargetSnapshotReaderIT` gerçek Oracle üzerinde PK ve unique çakışması, kısmi NULL, NLS, CHAR, tek SCN, birleşik anahtar, tırnaklı adlar, bağımsız unique indeks ve bind değerini doğrular. `ConflictScannerIT` şifreli paket üzerinden maskeleme, LOB farkı, salt okunur sorgular, sequence tüketmeme, değişmiş hedef veya paket ve kaynakların örtük birleştirilmemesini sınar. Testler yalnız bu koşuma ait ODT_TEST_ nesnelerini kullanır.

`ConflictBatchIT` sayısal birleşik anahtarları toplu okurken her adayın hedefini, ön görüntüsünü ve LOB özetini kontrol eder. Hedef verisi ilk aday sorgusundan önce başka bağlantıda değiştirilir. Bütün gruplar ilk SCN'deki değerleri döndürmelidir. Sorgu sayısı sınırı kayıt başına ayrı okumaya dönüşü yakalar. Hedef tipine sığmayan üretilen anahtar, geçersiz normal değer ve satır boyutu sınırı ayrıca sınanır.

Temiz doğrulama komutu `./mvnw.cmd -B -Poracle-it clean verify` olur. Son koşum sonucu [ilerleme kaydında](implementation-progress.md) tutulur.
