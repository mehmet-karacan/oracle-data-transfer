# Oracle Data Transfer SQL istemcisi yolu

Author: Mehmet KARACAN
Date: 2026-11-14

Bu belge SQLPlus ve SQLcl uyumluluk yolunun kapsamını ve mevcut geliştirme durumunu açıklar. Gözetimli yürütücü uygulanmıştır. Tam kabul ve operatör komutlarının durumu ayrıca izlenir. Süreç kanalının tek başına çalışması bütün ürün kabulü değildir.

## Kapsam

Onaylı ExecutionPlan, doğrulanmış şifreli paket ve önceden sabitlenmiş ID eşlemeleri kullanılır. SQL istemcisi operatör bilgisayarında çalışır. Hedef veritabanına ürün tablosu, paket veya uygulama kurulmaz. SQL istemcisi yolunda seçilmiş LOB kolonları, ekleme sonucunda oluşan anahtarlar, anahtar veya ilişki değiştiren trigger ve kayıt döngüleri engellenir. Bu durumlar tam özellikli JDBC yolunun ayrı doğrulama kurallarına tabidir.

SqlClientCapabilities mevcut hedef metadata özetini onaylı plana bağlar. Korunabilir anahtar ve sequence planını kabul edebilir. Kontrol SQL çalıştırmaz, ID ayırmaz ve hedefte veri değiştirmez. Onaylı plan oluşturulmuş olması sonraki canlı doğrulamayı kaldırmaz.

## Skaler ifadeler

OracleSqlLiteral önce mevcut OracleValueCodec ile hedef tipini, uzunluğunu ve hassasiyetini doğrular. Metinler ASCII UNISTR parçalarına çevrilir. Tırnak, ampersand, satır sonu ve istemci komutuna benzeyen metin doğrudan SQL komutu haline gelmez. UTF-16 surrogate çifti iki parçaya bölünmez. VARCHAR2 ve CHAR parçaları veritabanı karakter kümesine açıkça dönüştürülür. Oturumda NLS_NCHAR_CONV_EXCP açılır. Hedefteki son değer ayrıca doğrulanmalıdır.

Sayılar NLS ayarından bağımsız sayısal literal kullanır. Tarihler ve timestamp değerleri ANSI literal kullanır. Saat dilimi bölgesi varsa önce offset ile an belirlenir, sonra bölgeye çevrilir. Böylece yaz saati geçişindeki iki ayrı an korunur. RAW değerleri kısa hex parçalarıyla üretilir. Skaler metin 32.767 UTF-16 birimi, RAW 32.767 byte ile sınırlıdır. Gerçek kolonun daha düşük sınırı geçerlidir. Bu üst sınırlar bütün Oracle yapılandırmalarında bu boyutun kabul edildiği iddiası değildir.

Oracle resmi kaynakları: [UNISTR](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/UNISTR.html) ve [SQL literal kuralları](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/Literals.html).

## Süreç kanalı

ClientExecutable açıkça verilen istemci dosyasının sürüm çıktısını okur ve dosya özetini saklar. Süreç açılmadan dosya yeniden denetlenir. Çalıştırılabilir dosya özeti bütün istemci dağıtımının güvenlik incelemesi yerine geçmez. Operatör güvenilir Oracle istemci kurulumunu seçmelidir.

SqlClientChannel ayrı ve yalnız dosya sahibinin erişimine açık bir çalışma klasörü kullanır. Bağlantı parolası yalnız stdin üzerinden gönderilir. Parola süreç argümanına, SQL dosyasına veya uygulama loguna yazılmaz. SQLcl geçmişi kapatılır. Her iki istemcide otomatik commit ve çıkışta commit kapatılır. Kanal kendi başına commit kararı vermez.

SQLcl 26.2 Windows başlatıcısında iki davranış gerçek süreçle gözlendi. Açılış isteminden önce girdi gönderilmesi dosya sonunu bekleyen okuma yolunu açar. JAVA_TOOL_OPTIONS içinde tırnaklı user.home yolu ise başlatıcıyı kapatır. Kanal önce açılış istemini bekler. Java user.home değeri süreç çalışma klasörünü gösteren nokta olur. SQLcl ayrıca kendi özel klasörünü ayrı -home argümanından alır.

SQLcl 26.2 için FEEDBACK OFF kullanılmaz. Bağlantısız denemede bu seçenek bilinmeyen komut ve SP2-0158 çıktısını gizlemiştir. SQLcl için feedback açık tutulur ve desteklemediği SQLNUMBER ayarı gönderilmez. SQLPlus feedback davranışı ayrı ayarlanır.

Çıktı satır başına 32.768 karakter ve her komut alışverişinde 64 Mi karakter sınırında incelenir. Ham çıktı saklanmaz. SP2, ORA, PLS veya SQLcl hata başlığı kanalı başarısız yapar. Hazır işareti tam satır olmalıdır. SQL metnindeki veya başka metnin içindeki işaret kabul edilmez. Hata sonraki bir hazır işaretiyle temizlenmez. Kanal kapanırken yalnız kendi süreç ağacı sonlandırılır. Bu işlem commit sonucunun bilindiği anlamına gelmez.

## Plan betiği ve gerçek satır görüntüsü

SqlScriptRenderer onaylı planı, doğrulanmış paketi ve bütün aktif kayıtların önceden ayrılmış anahtarlarını ister. KeyMappingStore salt okunur bir kopyaya alınır. Sonraki eşleme değişikliği çıktıyı değiştirmez ve bu kopya yeni sequence değeri ayıramaz. Yazılmış bir eşlemeyi yeniden çıktı haline getirme girişimi reddedilir. Bu denetim kalıcı yeniden uygulama kilidinin yerine geçmez.

ScriptArtifact açık kayıtları topluca bellekte biriktirmez. Bütün kayıtların betik sınırları önceden denetlenir, işlem gerektiğinde doğrulanmış paket yeniden okunur. Paket kullanım boyunca açık tutulur. Mevcut hedefler tablo ve gerçek anahtar sırasıyla kilitlenir. Ön görüntü karşılaştırmasında audit üretim izni uygulanmaz. INSERT ve UPDATE blokları tam bir kaydı etkilemek zorundadır. Çıktı COMMIT veya başarılı EXIT komutu içermez.

SqlRowReader gerçek değeri SQL istemcisinin kendi oturumundan okur. Bu sayede commit edilmemiş değişiklikler ayrı bir JDBC bağlantısının görüntüsüyle karıştırılmaz. Metin ve tarih gösterimleri sıralı UTF-16BE hex parçaları, RAW alanlar doğrudan byte parçaları olarak döner. SqlRowImage kolon sırasını, parça numarasını, tamamlanma işaretini, veri tipini ve satır boyutunu doğrular. Eksik veya bozuk satır hazır kabul edilmez. Oracle takvimindeki sıfır yılının bulunmaması ISO tarih dönüşümünde ayrıca ele alınır.

SqlScriptStep yalnız açıkça izin verilmiş anahtar dışı audit alanlarının ilk yazımda farklı olmasını kabul eder. SqlPostimage gerçek ilk sonucu tipli özetlerle sabitler. Son kontrolde audit alanı dahil bütün kolonlar aynı kalmalıdır. Bileşik anahtarlar ve FK zincirleri önceden sabitlenmiş eşlemelerle yazılır. Bu bileşenler tek başlarına commit kararı vermez.

SqlTargetIdentity gerçek SQL oturumunun DB_UNIQUE_NAME, DB_NAME, CON_NAME, SERVICE_NAME, SESSION_USER ve CURRENT_SCHEMA değerlerini onaylı hedefle karşılaştırır. NULL ve dilsel eşitlik farkları göz ardı edilmez. JDBC sürücü sürümü SQLPlus sürücüsüyle eşit varsayılmaz. Tam metadata ve sürüm denetimi yürütücünün ayrıca yapacağı canlı kontrol kapsamındadır. Alanların Oracle tanımları [SYS_CONTEXT başvurusundadır](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/SYS_CONTEXT.html).

## Gözetimli yürütücü

SqlClientRunner bağlantı profili, CredentialProvider, operatör çalışma klasörü ve yanıt süresini alır. run çağrısı doğrulanmış istemciyi, ScriptArtifact, yeni RunJournal ve aynı plana ait LocalRunGuard gerektirir. Günlük ve yerel kilit çağırana aittir. Yürütücü kendi native ve JDBC bağlantılarını kapatır.

Canlı metadata, sürüm, gelen referans ve segment hazırlığı aynı bağlantı profiliyle açılan ayrı JDBC oturumunda denetlenir. JDBC oturumu iş verisini yazmaz. Native oturum SERIALIZABLE başlatır ve kendi hedef kimliğini doğrular. Ön görüntüler aynı native oturumda kilitlenir. Bağımsız tahsisler ve tam FIXED_MAPPING olayları veri yazımından önce kalıcı kaydedilir. SqlUniqueCheck dönüşmüş unique değerleri native oturumda kontrol eder. Ayrı JDBC bağlantısının commit edilmemiş veriyi gördüğü varsayılmaz.

Her işlemden sonra gerçek görüntü ve ROW_RESULT kaydedilir. Bütün son görüntüler yeniden okunur, constraint'ler IMMEDIATE doğrulanır, canlı metadata ve hedef kimliği tekrar denetlenir. Tamamlanma işareti ve kalıcı READY_TO_COMMIT sonrasında aynı native oturuma tek COMMIT gönderilir. Commit yanıtı kaybında tekrar commit veya rollback gönderilmez. Bilinen commit sonrasında terminal günlük yazılamaması COMMITTED ve journalRecorded=false olarak ayrılır.

Commit öncesi Java doğrulaması veya günlük hatasında sağlıklı native oturuma ROLLBACK gönderilir ve tamamlanma işareti beklenir. Kanal daha önce kapanmışsa rollback yanıtı doğrulanamaz ve ROLLBACK_UNKNOWN döner. Süreci kapatmak tek başına bilinen rollback kanıtı değildir. Aynı yerel planın yeniden çalıştırılması claim kaydıyla engellenir. Kurtarma gözlemi otomatik yeniden uygulama izni vermez.

İlk bütünleşme koşumunda iki istemci üzerinde commit, READY yazım hatası, değişen metadata ve yeni ID çakışması doğrulandı. Sonraki koşumda gerçek ara SQL ve SP2 hataları, eksik işaret, commit yanıtının uygulama sınırında kaybı ve terminal günlük hatası geçti. Uygulama sınırında yanıt kaybı fiziksel ağ kesintisi testi değildir. Genişletilmiş karma plan, gerçek audit üretimi ve bileşik FK zinciri iki istemcide commit edildi. Temiz ayrı koşumlarda 194 birim, 73 SQL istemcisi ve 186 Oracle testi geçti. Bütün ürünün son kabulü ayrıca izlenir.

Açık dosya yolu render-sql komutuyla ayrıca bağlandı. Varsayılan apply akışı açık dosya üretmez. render-sql tam plan onayı ve --allow-plaintext true gerektirir. ID tahsisleri ve sabit eşlemeler şifreli günlükte kalıcı olduktan sonra özel çalışma klasöründe transfer.sql yayımlanır. Bağımsız betik için [SQL kontrol blokları](sql-guards.md), dosya erişimi ve elle sonuç sınırları için [operatör rehberi](operator-guide.md) geçerlidir. Bu yolun güncel koşumları ilerleme kaydında izlenir. Elle çalıştırılan betik, gözetimli yürütücünün gerçek satır sonucu ve commit yanıtı günlüğünü sağlamaz. Günlük APPLYING olarak kalır ve otomatik tekrar engellenir.

Gerçek istemci sürümleri SQLPlus 19.33 ve SQLcl 26.2 olarak doğrulandı. Test kanıtları ve kalan kabul koşulları [uygulama ilerlemesinde](../implementation-progress.md) izlenir.

## Geliştirme testi

Java 21 ile `./mvnw.cmd -Psqlclient-it verify` bu paketin canlı testlerini çalıştırır. Yerel `.local/tools/clients.json` dosyasında `sqlplus.path` ve `sqlcl.path` alanları gerçek çalıştırılabilir dosya yollarını göstermelidir. Test bağlantısı mevcut `.local/credentials.env` dosyasından okunur. Dosyalar Git dışında kalır. Eksik istemci veya bağlantı testi atlanmış gösterilmez, koşum başarısız olur.

`oracle-it` ve `sqlclient-it` kabul komutları ayrı çalıştırılır. İlki bütün Oracle bileşenlerini, ikincisi SQL istemcisi paketini doğrular. İki profil birlikte etkinleştirilirse SQL istemcisi paketinin include seçimi geçerlidir. Bu birleşik komut bütün Oracle regresyonu yerine kullanılamaz.
