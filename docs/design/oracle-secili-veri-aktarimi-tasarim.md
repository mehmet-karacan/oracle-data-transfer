# Oracle Seçili Veri Aktarımı Tasarımı

| Field | Value |
| --- | --- |
| Author | Mehmet KARACAN |
| Date | 2026-11-14 |
| Status | Geliştirme öncesi tasarım önerisi |
| Version | 0.1 |

Bu belge, seçilen Oracle kayıtlarının ilişkileriyle birlikte şifreli taşınmasını ve mevcut veri bulunan Oracle ortamına kontrollü yüklenmesini tanımlar. Ürün adı kesinleşmediği için Oracle Seçili Veri Aktarımı çalışma adı kullanılmıştır. Kaynak kod veya ortam ayarı değiştirilmemiştir. Gerçek veritabanında doğrulama yapılmamıştır.

## 1. Kararlaştırılan kapsam ve tasarım varsayımları

Kullanıcı tarafından belirlenen kapsam:

- İlk sürüm Oracle kaynak ve Oracle hedef arasında çalışır.
- Seçilen tablolar, filtrelenen kayıtlar ve seçilen ilişkili kayıtlar taşınır.
- Hedefte mevcut kayıtlar bulunur. Çakışmalar uygulamadan önce gösterilir.
- Atla, güncelle ve yeni ID ile ekle kararları desteklenir.
- Yeni ID oluştuğunda gelen ilişkili kayıtların bağlantıları korunur.
- Şifreli paketi açan araç operatör bilgisayarında çalışabilir.
- Hedef ortama ek uygulama veya servis kurulması gerekmez. Mevcut SQL istemcileriyle çalışabilmek önemlidir.

Bu tasarımın önerdiği varsayımlar:

- Hedefte zorunlu yardımcı tablo, sequence, saklı paket, Java bileşeni, database link veya scheduler işi de oluşturulmaz. Çalışma verileri operatörde tutulur.
- İlk dağıtım Windows x64 için taşınabilir uygulama klasörüdür. Java 21 çalışma ortamı pakete dahil edilir. Operatörde ayrıca Java kurulması gerekmez.
- Oracle 19c ilk doğrulama tabanıdır. Gerçek kaynak ve hedef sürümü, RU, karakter seti ve saat dilimi dosyası uygulama öncesi uyumluluk kontrolüne girer. Başka sürümlere test yapılmadan destek sözü verilmez.
- Kaynak ve hedefe aynı anda erişim gerekmez. Dışa aktarma kaynak bağlantısıyla, ön kontrol ve yükleme hedef bağlantısıyla yapılır.
- İlk arayüz komut satırı ve etkileşimli çakışma listesidir. Ayrı web sunucusu veya masaüstü arayüz ilk sürümün koşulu değildir.
- Seçilen aktarım tek hedef transaction içinde uygulanır. Parçalı commit ve CDC ilk sürüm dışındadır.

## 2. Yaklaşımlar ve seçim

| Yaklaşım | Yararı | Bedeli veya sınırı | Karar |
| --- | --- | --- | --- |
| Operatör aracı ve Oracle SQL/PLSQL | Şifreleme operatörde kalır. Hedefte DDL gerektirmeden ön kontrol ve ID dönüşümü yapılır | Operatör hedefe bağlanabilmelidir | Temel yaklaşım |
| Hedefe aktarım paketi ve çalışma tabloları kurma | Merkezi işlem geçmişi ve büyük hacimli staging kolaylaşır | Hedefte kurulum, yetki ve yaşam döngüsü yönetimi gerekir | İlk sürüme alınmadı |
| Yalnız düz SQL dosyası taşıma | Mevcut SQL istemcisiyle çalıştırılabilir | Açık veri, ID dönüşümü, LOB ve tekrar çalıştırma yönetimi zorlaşır | Kontrollü uyumluluk yolu |

Kullanıcı operatör aracını kabul etmiştir. Aracın kendi bağlantısıyla çalışması ve SQL istemcisi uyumluluğunun aşağıdaki sınırlarla sağlanması bu belgenin teknik önerisidir.

### İki çalıştırma yolu

**Tam özellikli operatör yolu:** Araç JDBC Thin üzerinden kaynağı okur, hedefi karşılaştırır ve parametreli SQL/anonim PL/SQL ile yükler. Oracle Client kurulumu gerektirmez. Hedefteki sequence, identity ve doğrulanmış trigger davranışlarını kullanır.

**SQL istemcisi yolu:** Aynı onaylanmış karar planından SQL*Plus/SQLcl uyumlu yükleme betiği üretilir. SQLcl zorunlu bağımlılık değildir. İlk sürümde bu yol önceden ayrılmış sequence ID'leri veya korunabilir kaynak anahtarları olan, döngüsüz ve desteklenen skaler kolonlu aktarım için açılır. ID'yi değiştiren trigger, identity ile üretilmesi gereken anahtar, LOB veya desteklenmeyen tip varsa araç betik üretmez ve tam özellikli yolu önerir. Bu sınır sessiz veri kaybıyla aşılmaz.

SQL istemcisi yolu da ön kontrol için operatörün hedefe erişimini gerektirir. Tamamen bağlantısız hedef analizi vaat edilmez. Betik hedef kimliği ve ön kontrol koşullarını yeniden doğrular. Dışarıya verilen betik açık veri içerir. Açık betik varsayılan çıktı değildir, açık seçimle üretilir ve parola veya özel anahtar içermez. SQL*Plus betik desteği için [Oracle belgesi](https://docs.oracle.com/en/database/oracle/oracle-database/18/sqpug/using-scripts-in-SQL-Plus.html) esas alınır.

## 3. Bileşenler

| Bileşen | Görevi |
| --- | --- |
| Profil yöneticisi | Başlangıç kayıtlarını, ilişki yollarını, kolon kurallarını ve hedef eşlemelerini doğrular |
| Oracle metadata okuyucu | Erişilebilir tablo, kolon, PK, FK, unique anahtar, indeks, trigger ve ID üretim bilgilerini çıkarır |
| Kayıt seçici | Aynı SCN üzerinde tanımlı ilişkileri takip eder ve kayıtları tekilleştirir |
| Tip dönüştürücü | Oracle değerlerini kayıpsız paket gösterimine ve hedef bind değerlerine dönüştürür |
| Paket servisi | Veriyi parçalar, sıkıştırır, şifreler, imzalar ve bütünlüğünü doğrular |
| Karşılaştırma servisi | Hedef adaylarını ve kolon farklarını çıkarır |
| Karar planlayıcı | Operatör kararlarını, bağımlılık etkilerini ve hedef kimliğini bağlar |
| Anahtar eşleyici | Kaynak anahtarları hedef anahtarlarla ilişkilendirir |
| Uygulama motoru | Koşulları yeniden denetler, SQL/PLSQL uygular ve sonucu doğrular |
| Yerel işlem günlüğü | Şifreli karar, eşleme ve işlem durumu saklar. Belirsiz commit durumunu ayırır |

Veritabanı erişimi adaptör sınırında tutulur. İlk sürümde başka veritabanı adaptörü yazılmaz. İleriye dönük ayrım, Oracle tiplerinin gereksiz şekilde genel metne dönüştürülmesi anlamına gelmez.

## 4. Aktarım profili ve ilişki seçimi

Profil alan adları İngilizcedir. Temel alanlar `profileVersion`, `roots`, `relations`, `columns`, `targetMapping`, `matchRules`, `idStrategies`, `limits` ve `maskingRules` olur.

Başlangıç kayıtları anahtar listesi veya izinli kolon ve operatörlerden oluşan parametreli filtreyle seçilir. İlk sürümde kullanıcıdan veya paketten serbest SQL alınmaz. Nesne adları erişilebilir metadata ile eşleştirilir ve doğru Oracle identifier kurallarıyla işlenir. Filtre değerleri bind parametresidir.

Her ilişki için kaynak tablo, kolon çifti veya birleşik kolon grubu, yön ve takip kapsamı saklanır. PK yanında unique anahtara referans veren FK de desteklenir. FK kolon sırası korunur. Tanımlı olmayan iş ilişkileri açık profil kuralıyla eklenir, benzer kolon adına bakarak otomatik bağ kurulmaz. Oracle metadata kaynağı [ALL_CONSTRAINTS](https://docs.oracle.com/en/database/oracle/oracle-database/26/refrn/ALL_CONSTRAINTS.html) ve [ALL_CONS_COLUMNS](https://docs.oracle.com/en/database/oracle/oracle-database/26/refrn/ALL_CONS_COLUMNS.html) görünümleridir.

Örnek seçim, iki siparişten ilgili müşterilere, sipariş kalemlerine ve kullanılan ürünlere gider. Müşteriden diğer siparişlere geri dönmez. İlişki izni yalnız tablo çifti değil, seçilen başlangıçtan izlenen yol için değerlendirilir. Aynı tabloya başka yoldan gelmek yeni bir yayılım yetkisi oluşturmaz.

Tekilleştirme anahtarı kaynak kimliği, owner, tablo ve tip bilgisi korunmuş PK veya doğrulanmış unique anahtar tuple'ıdır. Unique anahtar kayıt kimliği veya iş eşleştirme anahtarı olarak kullanılacaksa ilk sürümde bütün kolonlarının NOT NULL tanımlı olması gerekir. NULL içerebilen unique tuple bu amaçla kabul edilmez. Nullable FK kolonları bu yasaktan etkilenmez ve Oracle referans kurallarıyla işlenir. `ROWID` kalıcı taşıma anahtarı olarak kullanılmaz. Güvenilir anahtarı olmayan tablolar ilk sürümde reddedilir. Ziyaret edilmiş kayıtlar sonsuz dolaşımı önler. Kayıt limiti aşılırsa paket kesilerek başarılı gösterilmez.

PK, unique, eşleştirme anahtarı ve takip edilen FK kolonları ilk sürümde maskelenemez veya dışlanamaz. Anahtar olmayan alanlar seçim tamamlandıktan sonra paketlemeden önce maskelenir. Hedef karşılaştırması ve önizleme taşınacak son maskeli değer üzerinden yapılır. Maskeleme yetkisiz veri erişimi sağlamaz. Hedefte zorunlu ve varsayılanı olmayan kolonun dışlanması ön kontrolde engellenir. Bağlantıları koruyan anahtar maskelemesi ayrı bir sonraki sürüm konusudur.

Tüm kaynak sorguları aynı SCN ile çalışır. Flashback yetkisi veya UNDO geçmişi yeterli değilse işlem durur. Farklı anlarda okuma moduna sessiz dönüş yapılmaz. Kaynak DDL değişimi de işlemi geçersiz kılar. [Oracle Flashback Query](https://docs.oracle.com/en/database/oracle/oracle-database/19/adfns/flashback.html)

## 5. Tipler ve sınırlar

İlk sürüm `NUMBER`, `VARCHAR2`, `NVARCHAR2`, `CHAR`, `NCHAR`, `DATE`, `TIMESTAMP`, `TIMESTAMP WITH TIME ZONE`, `RAW`, `CLOB`, `NCLOB` ve `BLOB` için açık kodlayıcılar içerir. `TIMESTAMP WITH LOCAL TIME ZONE`, `LONG`, `BFILE`, XMLTYPE, nesne ve koleksiyon tipleri ilk sürümde ön kontrolde reddedilir. Kapsam daha sonra ayrı testlerle genişletilir.

`NUMBER` tam ondalık metin, precision ve scale ile taşınır. JSON kayan noktalı sayı dönüşümü yapılmaz. Oracle `DATE` saat bilgisini de korur ve timezone eklenmez. Timestamp hassasiyeti ile varsa offset veya bölge kimliği saklanır. Kaynak ve hedef bölge kuralları uyumsuzsa otomatik düzeltme yapılmaz. NULL, Oracle boş metin davranışı ve boş LOB birbirinden tip kurallarıyla ayrılır. Üretilen, sanal ve görünmez kolonlar metadata üzerinden değerlendirilir. Sanal kolonlara doğrudan yazılmaz.

Önerilen ilk profil limitleri toplam 100.000 kayıt, toplam 1 GiB açılmış veri, skaler satır başına 1 MiB ve LOB başına 64 MiB'dir. Veri parçaları en fazla 4 MiB açılmış içerik taşır. LOB birden çok parçaya ayrılabilir. Bunlar ürün limitidir, ölçülmüş kapasite sonucu değildir. Limit artırımı performans testi gerektirir.

## 6. Paket ve anahtar yönetimi

Taşıma uzantısı önerisi `.odtp` olur. İçerikte sürümlü manifest, tipli NDJSON kayıtları ve LOB parçaları bulunur. Özel bir AES veya RSA uygulaması yazılmaz. Standart JWE ve JWS için bakımı yapılan bir JOSE kütüphanesi kullanılır.

- Her veri parçası bağımsız JWE nesnesidir. `alg=RSA-OAEP-256`, `enc=A256GCM` ve 3072 bit alıcı RSA anahtarı kullanılır.
- Her parçaya yeni rastgele 256 bit içerik anahtarı ve kütüphanenin ürettiği 96 bit IV verilir. GCM etiketi 128 bittir. Böylece paket boyutundan bağımsız olarak parçalar doğrulanabilir.
- Paket kimliği, parça sırası, içerik türü ve format sürümü protected header içinde bütünlük korumasına alınır. Header'a tablo veya kişi bilgisi yazılmaz.
- Her parça önce sıkıştırılır sonra şifrelenir. Çözme sırasında GCM doğrulaması sıkıştırılmış veriyi açmadan önce tamamlanır. Açılmış boyut ve toplam boyut limitleri uygulanır.
- Manifest parça sırası, parça sayısı, şifreli parça SHA-256 değerleri, tablo şemaları, satır sayıları ve kaynak SCN içerir. Manifest ayrı gönderen anahtarıyla `PS256` olarak imzalanır, ardından alıcıya JWE ile şifrelenir.
- İmza yalnız manifestin tam baytları üzerinde doğrulanır. Eksik, fazla, yinelenen, karışmış veya başka paketten alınmış parça reddedilir. Manifest ve tüm parça bütünlükleri doğrulanmadan hedef DML başlatılmaz.
- ZIP kapsayıcı kullanılırsa yalnız tanımlı sabit giriş adları kabul edilir. Yol geçişi, yinelenen giriş ve boyut sınırı ihlali reddedilir. Manifest açılmış boyutu en fazla 8 MiB, kapsayıcı giriş sayısı en fazla 8.192 olur. Küçük kayıtlar ortak parçalarda biriktirilir. Doğrulanan şifreli girişlerin uygulama sırasında değişmediği yeniden kontrol edilir.

JWE şifreleme ve korumalı header tanımı [RFC 7516](https://www.rfc-editor.org/info/rfc7516/) ile uyumludur. Nimbus JOSE+JWT aday kütüphanedir. Algoritma desteği [kütüphane belgelerinde](https://connect2id.com/products/nimbus-jose-jwt) bulunur. Başlıkta gelen algoritma otomatik kabul edilmez, yukarıdaki izin listesi uygulanır.

Alıcı açık anahtarı ve gönderen doğrulama anahtarı güvenilir yerel kayıt üzerinden seçilir. Paketin içinden gelen açık anahtara güvenilmez. Özel anahtarlar parola korumalı keystore veya kurumun mevcut anahtar deposunda tutulur. Parola komut satırına, profile, loga veya SQL dosyasına yazılmaz. Anahtar kimliği, yenileme ve eski paketleri açabilme politikası tanımlanır. Paket anahtarını kaybetmenin kurtarma etkisi işletim kılavuzunda açıklanır.

Karşılaştırma verileri, kararlar, ID eşlemeleri ve yerel journal da operatörün ayrı kurtarma anahtarıyla şifrelenir. Düz veri içeren geçici JSON dosyası varsayılan akışta oluşturulmaz. Bellek, işletim sistemi swap alanı ve crash dump koruması operatör makinesinin güvenlik koşuludur. Tam bellek sıfırlama garantisi verilmez.

Saklama süresi kurum profiline göre ayarlanır. İlk sürümde otomatik silme varsayılan olarak kapalıdır. COMMIT_UNKNOWN, APPLYING ve çözülmemiş çalışmalar süre dolduğu için silinmez. `cleanup` komutu yalnız açıkça seçilen terminal çalışmaların dosyalarını listeler ve siler. Anahtar deposu ile dağıtım dosyaları bu komutun kapsamına girmez. Dosya silme güvenli fiziksel silme garantisi olarak sunulmaz.

## 7. Çakışma analizi ve karar modeli

Hedef eşleştirmesi Oracle'ın kendi tip, NULL, collation ve unique kurallarıyla sorgulanır. Yalnız uygulama tarafı metin karşılaştırmasına dayanılmaz. PK, unique constraint, görünür unique indeks ve profilde onaylanmış iş anahtarı kontrol edilir. Fonksiyon tabanlı unique indeks için güvenli değerlendirme sağlanamıyorsa tablo desteklenmeyen ön kontrol koşulu olarak işaretlenir.

| Durum | Varsayılan davranış |
| --- | --- |
| Hedefte eşleşme yok | Kaynak ID'yi koruyarak ekle veya profil ID stratejisini uygula |
| Onaylı iş anahtarıyla tek hedef eşleşmesi | Kolon farklarını göster ve karar bekle |
| PK aynı, iş kimliği farklı | ID çakışması olarak göster. Güncelle veya yeniden kullan seçeneğini otomatik açma |
| Farklı unique anahtarlar farklı hedef satırlara gidiyor | Belirsiz eşleşme olarak durdur |
| Birden çok kaynak satır aynı hedef kayda gidiyor | İlk sürümde otomatik birleştirmeyi reddet |
| Yeni ID verilse bile diğer unique alan çakışıyor | Eklemeyi engelle. Profil veya kayıt kapsamı düzeltilerek yeni ön kontrol iste |

Kararlar kaynak kayıt bazında saklanır. Tablo varsayılanı yalnız operatör açıkça seçerse uygulanır. Çözülmemiş karar varken yükleme başlamaz.

| UI seçimi | İç karar | Etki |
| --- | --- | --- |
| Atla ve mevcut kaydı kullan | `SKIP_REUSE` | Hedef satıra yazılmaz. Doğrulanmış hedef anahtar eşlemeye kaydedilir |
| Atla ve bağlı aktarımı dışla | `SKIP_EXCLUDE` | Satır dışlanır. Eksik bağımlılık doğuran alt kayıtlar yeniden değerlendirilir |
| Güncelle | `UPDATE` | Yalnız izinli ve seçilmiş kolonlar güncellenir. Hedef anahtar korunur |
| Yeni ID ile ekle | `INSERT_NEW` | Hedef üretim mekanizmasıyla yeni anahtar alınır ve gelen FK'lar dönüştürülür |
| Kaynak anahtarla ekle | `INSERT_PRESERVE` | Uyumlu ve çakışmasız kaynak anahtar korunur |

`SKIP_EXCLUDE` etkisi önizlemede satır bazında gösterilir. Bir kaydın başka seçilmiş yoldan da gerekli olması halinde körlemesine silinmez. Doğrulanmış başka parent eşlemesi yoksa bağımlı kayıt dışlanır veya operatöre çözülmemiş bağımlılık verilir. Varsayılan davranış işlem engelidir.

Güncellemede PK ve başkalarının referans verdiği unique iş anahtarları değiştirilmez. FK kolonu güncellenecekse yeni bağlantı fark olarak ayrıca gösterilir ve anahtar eşlemesiyle doğrulanır. NULL ile hedef dolu değeri silme varsayılan olarak kapalıdır. Tetiklenen iş kuralları rapora dahil edilir. Mevcut hedef çocukları silinmez veya yeni kopyaya topluca taşınmaz.

Ön kontrol sonucu paket hash'i, profil hash'i, hedef servis/PDB/schema kimliği, hedef metadata özeti, satır karşılaştırma değerleri ve karar sürümüyle bağlanır. Bağlantı takma adı tek başına hedef kimliği sayılmaz. Erişim politikası veya VPD nedeniyle görünmeyen kayıt, kesin olarak yok kabul edilmez. Son DML constraint kontrolleri geçerliliğini korur.

## 8. ID eşlemesi ve yükleme sırası

Eşleme anahtarı `packageId + sourceOwner + sourceTable + sourceKeyTuple` olur. Değer `targetOwner + targetTable + targetKeyTuple + action + allocationState` içerir. Anahtar tuple'ı kolon sırası ve Oracle tipiyle saklanır. Hash tek başına kimlik değildir.

Örnek:

| Kaynak kayıt | Karar | Hedef kayıt |
| --- | --- | --- |
| CUSTOMERS(100) | INSERT_NEW | CUSTOMERS(8500) |
| ORDERS(200), CUSTOMER_ID=100 | INSERT_NEW | ORDERS(9200), CUSTOMER_ID=8500 |
| ORDER_ITEMS(300), ORDER_ID=200 | INSERT_PRESERVE | ORDER_ITEMS(300), ORDER_ID=9200 |

FK unique anahtara referans veriyorsa o referans kolonlarının hedef değerleri de eşleme kaydında tutulur. Birleşik FK bütün olarak dönüştürülür. NULL referans, Oracle kurallarına göre ele alınır. Birleşik PK'nin parent FK içeren kısmı dönüştürülünce oluşan yeni child anahtarı diğer alt ilişkilere de aktarılır.

ID stratejileri:

- `SEQUENCE`: Profilden doğrulanmış mevcut sequence kullanılır. `MAX(ID)+1` yasaktır. Ayrılan değerler rollback ile geri verilmez ve boşluk olması hata sayılmaz.
- `IDENTITY_OR_TRIGGER`: INSERT sonrasında gerçek anahtar `RETURNING` ile alınır. Trigger anahtarı değiştirebiliyorsa önceden tahmin edilen değer kullanılmaz.
- `PRESERVE`: Hedef üretim mekanizmasıyla uyumu doğrulanmış kaynak anahtarı kullanılır. Sequence ile yönetilen bir anahtarı korumak ileride çakışma yaratacaksa işlem engellenir. Sequence otomatik yeniden ayarlanmaz.
- `COMPOSITE`: Değişmeyen parçalar korunur, parent referans parçaları eşlenir. Yeni bağımsız parça üretimi için açık strateji yoksa INSERT_NEW sunulmaz.

Oracle JDBC DML returning ile gerçek anahtar alınabilir. DML returning, JDBC batch update ile birlikte kullanılamadığı için bu satırlar ayrı yürütülür. [Oracle JDBC DML returning](https://docs.oracle.com/en/database/oracle/oracle-database/19/jjdbc/Oracle-extensions.html)

LOB ile üretilen ID aynı INSERT içinde bulunuyorsa JDBC geçici LOB nesnesi doldurulur ve locator olarak bind edilir. RETURNING ile doğrudan stream bind birleştirilmez. Geçici LOB aynı oturumda işlem sonrasında serbest bırakılır. Bu yol gerçek sürücü ve Oracle kombinasyonunda doğrulanmadan desteklenmiş sayılmaz. Başarısız yetenek kontrolünde birleşim reddedilir. Önce EMPTY_BLOB yazıp sonra UPDATE yaparak trigger davranışı sessizce değiştirilmez.

Satır bağımlılık grafiğinde parent önce, child sonra işlenir. Tablo döngüsü tek başına kayıt döngüsü sayılmaz. İlk sürüm gerçek kayıt döngülerinde yalnız anahtarları önceden belirlenebilen ve ilgili FK'ları zaten DEFERRABLE olan grupları destekler. Yalnız ilgili constraint'ler transaction içinde ertelenir ve commit öncesi tekrar IMMEDIATE doğrulanır. Diğer döngüler açıklayıcı raporla durur. Constraint kapatma, yeniden oluşturma veya iki aşamalı NULL yazma yapılmaz. [Oracle SET CONSTRAINTS](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/SET-CONSTRAINTS.html)

## 9. Eşzamanlı değişiklik ve transaction

Ön kontrol salt okunurdur. Uzun süreli hedef kilidi tutmaz. Uygulama tek bağlantıda, autocommit kapalı ve Oracle SERIALIZABLE transaction ile başlar. Hedef kimliği, metadata ve karar planı tekrar doğrulanır. Kullanılacak mevcut kayıtlar deterministik anahtar sırasıyla kilitlenir ve ön kontroldeki değerlerle yeniden karşılaştırılır. İlk sürümde kilit bekleme sınırı 30 saniyedir. Süre aşımı veya deadlock bütün aktarımı durdurur. LOB farkı tipli içerik özeti ve gerekirse içerik karşılaştırmasıyla kontrol edilir.

İş anahtarıyla eşleştirme ilk sürümde etkin ve doğrulanmış unique constraint ile desteklenmelidir. Yalnız uygulama kuralıyla benzersiz sayılan bir alan için yarış koşullarını çözmüş gibi davranılmaz. Sonradan oluşan insert çakışması ve serialization hatasında rollback yapılır ve yeni ön kontrol istenir. Beklenmeyen etkilenen satır sayısı da hatadır.

Güncellenen kolonlar için ön görüntü, eklenen satırlar için gerçek anahtar ve beklenen son görüntü şifreli journal'a yazılır. Journal'ın kalıcı yazımı başarısızsa commit gönderilmez. Doğrulama sadece satır sayısı değildir. Her eşlenen kayıt, dönüştürülen FK, yazılabilir kolon değeri ve LOB özeti kontrol edilir. Trigger'ın değiştirmesine izin verilen kolonlar önceden profilde tanımlı olmalıdır.

Hazırlama veya temizlik sırasında hedef DDL çalıştırılmaz. DDL'nin örtük commit davranışı nedeniyle iş transaction'ına DDL eklenmez. [Oracle transaction belgesi](https://docs.oracle.com/en/database/oracle/oracle-database/19/cncpt/transactions.html)

Trigger veya çağırdığı kod autonomous transaction, dış servis, dosya veya kuyruk etkisi oluşturuyorsa ana transaction rollback'i bunları geri alamayabilir. Trigger varlığı keşfedilir. İçeriği görünmüyorsa veya yan etkisi belirsizse tablo, ortam sahibinin doğruladığı profil olmadan yüklemeye açılmaz. Araç bütün trigger kodlarını otomatik olarak güvenli ilan etmez.

## 10. Tekrar çalıştırma ve belirsiz commit

Durumlar `EXPORTED`, `VERIFIED`, `PREVIEWED`, `DECIDED`, `APPLYING`, `READY_TO_COMMIT`, `COMMITTED`, `ROLLED_BACK` ve `COMMIT_UNKNOWN` olur.

Operatörde paket, hedef ve plan kimliği için işlem kilidi tutulur. Aynı yerel işlem kaydı COMMITTED ise otomatik yeniden uygulama reddedilir. Çökme sonrası APPLYING durumu da veritabanı oturumunun sonlandığı doğrulanana kadar güvenle geri alınmış sayılmaz.

Commit gönderildikten sonra bağlantı koparsa sonuç COMMIT_UNKNOWN olur. Yeniden başlatmada READY_TO_COMMIT kaydı bulunan fakat kesin terminal kaydı bulunmayan çalışma da commit gönderilmiş olabileceği için COMMIT_UNKNOWN kabul edilir. Araç yeni ID üretip aynı paketi otomatik tekrar yüklemez. Kalıcı eşlemeler ve ön/son görüntülerle hedef salt okunur uzlaştırmaya alınır. Arada başka değişiklik veya kanıt eksikliği varsa sonuç belirsiz kalır ve operatör değerlendirmesi gerekir.

Hedefte transaction ile birlikte yazılan kalıcı işlem kaydı olmadığı için farklı bilgisayarlar arasında mutlak exactly-once garantisi verilmez. Bu, hedefte sıfır kurulum tercihinin açık sınırıdır. İleride böyle bir garanti gerekirse hedef işlem tablosu ayrı bir mimari kararla eklenir.

Commit öncesi hata, uygulamanın iş DML'ini rollback eder. Sequence tüketimi ve bağımsız trigger etkileri bu kapsama girmez. Commit sonrası geri alma sıradan ROLLBACK değildir. İlk sürüm otomatik ters işlem yapmaz. Şifreli ön görüntü ve eşleme üzerinden ayrı bir geri dönüş planı hazırlanır ve hedefte sonradan yapılan değişiklikler korunur.

## 11. Kullanım akışı

Planlanan komut ailesi `inspect`, `export`, `verify`, `preview`, `decide`, `apply`, `render-sql`, `reconcile`, `report` ve `cleanup` olur. Bunlar henüz çalışan komutlar değildir.

Operatör profili seçer, kaynak kayıtlara ilişkin kapsamı görür ve şifreli paketi oluşturur. Hedefte paketi doğrular, çakışmaları inceler ve kararları kaydeder. Son ekranda hedef kimliği, eklenecek/güncellenecek/atlanacak kayıt sayısı, yeni ID etkileri ve çözülmemiş durumlar gösterilir. Uygulama yalnız bu somut planın açık seçimiyle başlar. Gizli kolonlar genel raporda maskelenir. Ayrıntı gösterimi yetkili operatörün oturumuyla sınırlıdır.

SQL istemcisi betiği oluşturulursa tüm ID eşlemeleri önceden sabitlenmiş olur. Betik aynı planın hedef kimliği, ön görüntü ve eşleşme sorgularını tekrar çalıştırır. Tek oturum ve tek transaction kullanır. SQL*Plus hata davranışı hem SQL hem işletim sistemi hatasında çıkış ve rollback olacak şekilde ayarlanır. Anonim bloklar hataları yutmaz. SQL*Plus substitution kapatılır. Skaler değerler için ortak kodlayıcı tırnak, satır sonu, Türkçe karakter, byte sınırı ve NLS bağımsız sayı/tarih gösterimini doğrular.

SQL*Plus SP2 istemci hataları yalnız WHENEVER SQLERROR ile kapsanmış sayılmaz. Desteklenen çalıştırma operatör aracının `SqlClientRunner` gözetimindedir. Betik kendi başına COMMIT veya başarılı EXIT içermez. Runner istemci çıktısını hassas içeriği loglamadan izler. Beklenen işlem sayısı, son veri doğrulaması ve çalışmaya özgü hazır işareti yoksa commit göndermez. SP2, ORA veya PLS hatasında işlem başarısızdır. Hazır işaretinden ve journal'ın durable READY_TO_COMMIT yazımından sonra aynı açık oturuma COMMIT gönderilir. Runner yanıt kaybını COMMIT_UNKNOWN olarak kaydeder. Aracın dışında elle çalıştırma inceleme amaçlı ileri kullanım olarak belgelenir ve otomatik başarı güvencesi verilmez. Normal SQL*Plus çıkışının commit etkisi özellikle belirtilir. Betiğin elle tekrar çalıştırılması bütün karar planını yeniden doğrulamak zorundadır, exactly-once garantisi bu yola da verilmez.

## 12. Kabul koşulları ve geliştirme öncesi ortam bilgileri

İlk sürüm ancak aşağıdaki senaryolar gerçek Oracle test ortamında geçtiğinde kullanılabilir:

1. Seçilen iki sipariş ve gerekli bağımlılıkları gelir, aynı müşterinin diğer siparişleri gelmez.
2. Aynı ID altında farklı müşteri güncellenmez veya yanlış parent olarak kullanılmaz.
3. Yeni parent ID'si bütün seçilmiş child ve birleşik FK değerlerine doğru yansır.
4. SKIP_REUSE ile SKIP_EXCLUDE farklı ve açık sonuç üretir.
5. Diğer unique alan çakışması INSERT_NEW ile gizlenmez.
6. Preview sonrası değişen hedef için yazma yapılmaz veya transaction geri alınır.
7. Hatalı parça, yanlış anahtar, geçersiz imza ve eksik paket hedef DML başlatamaz.
8. NUMBER, Türkçe karakter, tarih hassasiyeti, NULL, boş LOB ve büyük alanlar kayıpsız taşınır.
9. Commit sırasında bağlantı kesilince otomatik yeniden yükleme yapılmaz.
10. CREATE TABLE/PROCEDURE yetkisi olmayan hesapla desteklenen aktarım tamamlanır.
11. SQL*Plus ve SQLcl uyumluluk yolunda desteklenen aynı plan aynı hedef sonucu üretir.
12. Süreç logu, hata raporu ve komut satırında parola, özel anahtar veya açık hassas kayıt bulunmaz.

Uygulama başlamadan alınacak ortam bilgileri, planı yazmayı engellemez ancak uyumluluk testinin girdisidir: gerçek Oracle/RU sürümleri, kullanılabilir SQL istemcileri, örnek tablo DDL'leri ve ilişkileri, ID üretim kuralları, trigger yan etkileri, izinli iş anahtarları, erişim/VPD kuralları, ağ ve anahtar deposu koşulları, beklenen veri ve LOB hacmi. Bunlar için tahmini gerçek ortam bilgisi üretilmemiştir.

Java/JDBC önerisi Oracle'ın [JDBC uyumluluk matrisi](https://docs.oracle.com/en/database/oracle/oracle-database/26/jjdbc/JDBC-getting-started.html) doğrultusundadır. Kesin sürümler ilk geliştirme görevinde doğrulanıp bağımlılık kilidine alınacaktır.
