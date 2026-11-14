# Oracle Data Transfer işlem günlüğü

Author: Mehmet KARACAN
Date: 2026-11-14

## Amaç ve güncel kapsam

İşlem günlüğü operatör kararlarını, bağımsız anahtar tahsislerini, gerçek hedef eşlemelerini ve ön/son görüntüleri operatör bilgisayarında şifreli saklar. Veritabanı transaction kaydı değildir. Günlük yazıcısı, dosya taşıma katmanı ve yerel çalışma kaydı uygulanmıştır. [Transaction motoru](transaction-apply.md) günlüğü gerçek uygulama akışında kullanır. Kesinti sonrası okuyucu ve salt okunur uzlaştırma [kurtarma rehberinde](operations/recovery.md) açıklanır. Bütün ürün kabulü ayrı dağıtım maddesidir.

## Dosya sözleşmesi

Dosya yalnız CREATE_NEW ile oluşturulur. Var olan dosyaya ekleme veya üzerine yazma yapılmaz. İlk 8 byte `ODTJ0001`, sonraki 16 byte çalışma UUID değeridir. UUID iki big-endian long olarak yazılır. Her çerçeve 4 byte big-endian uzunluk ve bu uzunluktaki ASCII compact JWE içerir.

| Sınır | Değer |
| --- | --- |
| Açık olay | En çok 4 MiB |
| Şifreli çerçeve | En çok 8 MiB |
| Dosya | En çok 8 GiB |
| Çerçeve sayısı | En çok 1.000.000 |
| Tek karar grubu | En çok 1.000 kayıt ve olay byte sınırı |

Yazıcı dosyanın tamamını kilitler. Her başarılı eklemede `FileChannel.force(true)` tamamlanır. Bellekteki olay aşaması bundan sonra ilerler. Her yazım veya doğrulama hatası aynı yazıcıyla devamı engeller. Başarısız oluşturmanın kısmi dosyası otomatik silinmez.

Salt okunur tarama açık yazıcı varken reddedilir. Çerçeve boyu, sıra, önceki içerik özeti, imza ve şifre kontrol edilir. Tüketici yalnız doğrulanmış çerçeveleri alır. Sonraki çerçeve bozuk olabileceği için bütün tarama bitmeden kurtarma veya uygulama kararı verilmemelidir.

## Şifreleme ve plan bağı

Her olay önce PS256 ile imzalanır. İmzalı içerik ayrı alıcı anahtarı için RSA-OAEP-256 ve A256GCM ile şifrelenir. RSA anahtarları 3072 bittir. Her çerçevede yeni AES anahtarı ve IV kullanılır. Paket ve günlük protokol başlıkları ayrıdır. Günlükte `ODTJ` ve `ODTJ-EVENT` tipleri kullanılır. Sıkıştırma veya dış anahtar adresi kabul edilmez.

İmzalı ve şifreli başlıklar çalışma UUID, sıra ve önceki şifreli çerçevenin SHA-256 özetini içerir. İlk önceki özet 64 sıfırdır. Güvenilir anahtarlar yerel KeyProvider üzerinden seçilir. Ürün akışında günlük için paket anahtarlarından ayrı operatör kurtarma anahtarları seçilmelidir.

İlk olay RunBinding taşır. Paket UUID, paket ve profil özetleri, önizleme ve hedef metadata özetleri, karar ve plan özetleri, tam hedef kimliği, karar revision değeri ve kayıt sayısı birlikte bağlanır. `updateGeneration` listesi varsa kaynak tablo, hedef tablo ve izinli UPDATE audit kolonlarını bağlar. Liste yok yerine boş liste kullanılır. RunBinding.requirePlan uygulama öncesinde aynı planın kullanıldığını denetler. Bu bağ canlı metadata veya hedef kayıt kontrolünün yerine geçmez.

## Olaylar ve geçişler

| Olay | Saklanan bilgi |
| --- | --- |
| HEADER | RunBinding |
| DECISIONS | Sıralı kayıt kararları |
| STATE | İşlem aşaması |
| ALLOCATION | Ayrılmış değerler ve INSERT sonucunu bekleyen kolonlar |
| FIXED_MAPPING | SQL yazımından önce sabitlenmiş tam hedef anahtarı ve referans değerleri |
| BEFORE_IMAGE | Mevcut hedefin anahtarı ve kontrol edilen kolon değerleri |
| ROW_RESULT | Gerçek hedef eşlemesi ve doğrulanacak son değerler |

JSON alanları kapalıdır. İç içe bilinmeyen alan, eksik alan, yinelenen alan, yanlış veri tipi, bozuk UTF-8 veya sınırı aşan olay reddedilir. NULL yalnız sözleşmenin izin verdiği alanlarda kabul edilir. LOB görüntüsü tip, uzunluk ve içerik özeti taşır. Önceki LOB içeriğinin otomatik geri yükleme yedeği değildir.

Yeni günlük PREVIEWED aşamasındadır. Bütün kararlar sayı ve özet bakımından eşleşince DECIDED olabilir. APPLYING sonrasında etkin kayıtların tahsis ve sonuç olayları yazılır. UPDATE ve SKIP_REUSE ayrıca aynı hedefin ön görüntüsünü gerektirir. Sonuç eşlemesinin paket, kaynak, eylem ve hedef bağı kontrol edilir. Seçilmemiş kolonların değişmesi yalnız UPDATE için RunBinding içindeki açık audit izniyle kabul edilir. İzin kaynak ve hedef tablosuyla eşleşmeli, operatörün yazdığı kolonlarla ve referans değerleriyle kesişmemelidir. SKIP_REUSE bu izni kullanamaz.

SQL yürütücüsü bütün bağımsız tahsislerden sonra her etkin kayıt için FIXED_MAPPING yazar. Bu olay ALLOCATED durumunu taşır ve türetilmiş bileşik anahtar parçalarını da kapsar. Anahtar dışı audit kolonları hâlâ üretim bekleyebilir fakat bekleyen kolon referans eşlemesinde bulunamaz. İlk sonuçtan sonra sabit eşleme eklenemez. Sabit eşleme yolu kullanıldıysa bütün etkin kayıtların eşlemeleri tamamlanmadan ROW_RESULT kabul edilmez. Gerçek sonuç aynı hedef ve referans değerlerine bağlı kalır. CHAR ve NCHAR dolgusu aynı anahtarın farklı yazımı olarak ele alınır.

RecoverableRun.fixedMappings yazım öncesi eşlemeleri ayrı verir. Yalnız ROW_RESULT bulunan kayıtlar mappings ve afterImages alanlarında görünür. Sabit eşleme tek başına yazım veya commit kanıtı değildir. Önceki JDBC günlüklerinde FIXED_MAPPING bulunması gerekmez. Olay ailesini tanımayan eski okuyucu yeni olayı reddeder, sessizce atlamaz.

Bütün etkin kayıtlar sonuçlanmadan READY_TO_COMMIT yazılamaz. Bu olay veritabanına commit göndermez. Yürütücü bütün planı ayrıca doğrulamalı ve kalıcı READY_TO_COMMIT dönüşünden sonra commit göndermelidir. COMMITTED veya ROLLED_BACK olayları yalnız ilgili veritabanı işleminin sonucu biliniyorsa yazılmalıdır. Commit sonucu bilinmiyorsa COMMIT_UNKNOWN gerekir. Günlük yazıcısı bu dış olayların gerçekten gerçekleştiğini kendi başına kanıtlayamaz.

## Yerel tekrar çalıştırma sınırı

LocalRunGuard paket UUID, tam hedef kimliği ve plan hash üzerinden aynı çalışma klasöründe sabit bir claim dosyası seçer. Çalışma UUID ve günlük dosya adının değişmesi yeni hak oluşturmaz. Kilit altında ilk kalıcı claim yazılır. Dolu veya kısmen yazılmış eski claim otomatik değiştirilmez. Kapanış claim dosyasını korur ve aynı planın tekrar alınmasını engeller.

Yürütücü çalışma hakkını DML ve commit öncesinde yeniden kontrol etmelidir. Rollback sonrasında da eski plan doğrudan tekrar uygulanmaz. Yeni önizleme ve karar planı oluşturulur. Çözülmemiş claim dosyaları genel temizlik kapsamında silinmemelidir.

## Güvence sınırları ve testler

Geçerli son çerçevelerin bütünüyle kaldırılması, bağımsız bir son özet kaydı olmadan bu dosyadan anlaşılamaz. Şifreli zincir değiştirme ve sıra bozulmasını yakalar fakat dosyanın tarihteki en uzun halini kanıtlamaz. Claim kaybı, başka çalışma klasörü veya başka bilgisayar için mutlak tek uygulama garantisi verilmez. FileChannel kalıcı yazım isteği fiziksel elektrik kesintisinin bağımsız kabul testi olarak sunulmaz.

Java 21 birim testleri gerçek RSA anahtarları ve yerel dosya kilitleri kullanır. Geçersiz anahtar, başlık, çerçeve, sıra, kısmi yazım, hatalı durum geçişi ve tekrar çalışma sınanır. OracleUpdateWriterIT gerçek skaler ve LOB güncellemesini günlükle birlikte sınar. Testin açık rollback işlemi eski veriyi geri getirir. Bu senaryo bütün aktarım motoru veya belirsiz commit kabulünün yerine geçmez.
