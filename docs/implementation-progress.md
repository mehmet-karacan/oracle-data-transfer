# Oracle Data Transfer uygulama ilerlemesi

Author: Mehmet KARACAN
Date: 2026-11-14

Kullanıcının bütün ürünü tamamlama talebi bu listeden izlenir. Her tamamlanan madde test kanıtı, Türkçe ASCII commit mesajı ve push ile kapanır. Önceki başlangıç raporu tarihsel kanıt olarak korunur.

| Madde | Kapsam | Durum | Kanıt |
| --- | --- | --- | --- |
| 1 | Proje ve profil temeli | Tamamlandı | 5b06f9b, 36 birim testi ve 1 Oracle smoke testi |
| 2 | Oracle metadata ve canlı profil doğrulaması | Tamamlandı | db7f842 commit ve push, Java 21 ile -Poracle-it clean verify, 39 birim ve 20 canlı Oracle testi geçti |
| 3 | Tutarlı seçili kayıt ve ilişki toplama | Tamamlandı | fe5874f commit ve push, Java 21 ile -Poracle-it clean verify, 39 birim ve 41 canlı Oracle testi geçti |
| 4 | Kayıpsız veri tipleri ve maskeleme | Tamamlandı | edb8044 commit ve push, Java 21 ile -Poracle-it clean verify, 51 birim ve 54 canlı Oracle testi geçti |
| 5 | İmzalı ve şifreli paket | Tamamlandı | Temiz Oracle koşumunda 79 birim ve 58 canlı Oracle testi geçti. Aynı üretim kodunda ek yinelenen çerçeve kontrolüyle 80 birim testi geçti |
| 6 | Hedef karşılaştırması ve çakışma raporu | Tamamlandı | Java 21 ile -Poracle-it clean verify, 92 birim ve 73 canlı Oracle testi geçti |
| 7 | Operatör kararları ve bağımlılık etkileri | Tamamlandı | Java 21 ile temiz -Poracle-it clean verify koşumunda 126 birim ve 91 canlı Oracle testi geçti |
| 8 | ID eşleme ve ilişki dönüşümü | Tamamlandı | Java 21 ile temiz -Poracle-it clean verify koşumunda 134 birim ve 127 canlı Oracle testi geçti |
| 9 | Transaction ile uygulama ve doğrulama | Tamamlandı | Java 21 ile temiz -Poracle-it clean verify koşumunda 166 birim ve 167 canlı Oracle testi geçti |
| 10 | Kesinti, journal ve uzlaştırma | Tamamlandı | Java 21 ile temiz -Poracle-it clean verify koşumunda 175 birim ve 180 canlı Oracle testi geçti |
| 11 | SQL*Plus ve SQLcl yolu | Tamamlandı | Temiz ayrı koşumlarda 194 birim, 73 SQL istemcisi ve 186 Oracle testi geçti. Commit ve push kaydı Git geçmişindedir |
| 12 | Operatör akışı, dağıtım ve son kabul | Bekliyor | |

Referanslar: [Tasarım](design/oracle-secili-veri-aktarimi-tasarim.md) ve [Geliştirme planı](plans/oracle-secili-veri-aktarimi-gelistirme-plani.md). Kullanıcının son listesi veri kodlamasını ayrı madde saydığı için bu tablodaki numaralar geliştirme planındaki görev numaralarından farklı olabilir.

## Uygulama kararları

- Mevcut codex/profile-foundation dalında ve kullanıcının belirttiği klasörde devam edilir.
- Kimlik dosyasının içeriği çıktıya veya Git'e alınmaz. Test fixture'ları yalnız bu koşumda oluşturulan ODT_TEST_ nesneleridir.
- Metadata keşfi kendi başına yükleme yetkisi oluşturmaz. Hedef trigger ve VPD gibi belirsiz yan etkiler açık engel olarak raporlanır.
- İlk Oracle bağlantı yolu JDBC Thin'dir. TCP bağlantısında Oracle native şifreleme ve bütünlük zorunlu istenir. TCPS seçeneğinde sunucu kimliği doğrulaması kapatılmaz.

## Metadata maddesi kanıtı

2026-11-14 tarihinde Oracle 19c test servisinde tablo, kolon, birleşik PK ve FK, unique referansı, identity, trigger, sequence ve tırnaklı kolon keşfi doğrulandı. Olmayan nesne, hatalı profil, eksik metadata, sahte FK, yanlış anahtar sırası, desteklenmeyen tip ve korunması gereken kolonun profilden çıkarılması reddedildi. Koşumda başarısız veya atlanan test yoktur.

Testler Java fixture kullanır. Rastgele isimler ve yalnız başarıyla oluşturulan nesneleri temizleme kaydı, sabit SQL fixture yerine seçildi. Ürün metadata sorguları gerçek bağlantı üzerinde SELECT dışında sorgu gönderilemeyecek test sarmalayıcısıyla da çalıştı. Ayrı CREATE yetkisi olmayan gerçek hesap ve canlı TCPS uç noktası doğrulaması henüz yoktur. Bunlar son kabul matrisinde açıkça izlenecek, mevcut kanıt bu sonuçları sağlıyor gibi sunulmayacaktır.

## Seçim maddesi kanıtı

2026-11-14 tarihinde tek SCN okuyucusu ve izinli yol yürütücüsü gerçek Oracle üzerinde doğrulandı. İki sipariş seçildiğinde ortak müşteri ve ürün tekilleştirildi, üçüncü sipariş alınmadı. Farklı başlangıçların ilişki izinleri ayrıldı. Dolaşım arasında güncellenen parent eski SCN üzerinden okundu. Birleşik PK, unique referansı, kısmi NULL FK, tırnaklı tablo ve kolon, ulusal karakter filtresi ve nanosaniyeli timestamp anahtarı doğrulandı.

Kayıt veya anahtar projeksiyonu boyut sınırında sonuç kesilerek başarılı gösterilmez. Eksik mantıksal parent ve değişmiş metadata seçimi durdurur. UNDO yetersizliği için JDBC sınırında ORA-01555 enjekte edildi, gerçek veritabanının UNDO alanı tüketilmedi. Geçersiz DDL görüntüsü gerçek test tablosunda sınandı. Kodlayıcı ve LOB aşaması henüz tamamlanmadığından tam payload boyut kabulü bu maddeye ait değildir. Ayrıntılar [seçim rehberindedir](selection.md).

## Veri kodlama maddesi kanıtı

2026-11-14 tarihinde temiz derleme ile 51 birim ve 54 canlı Oracle testi geçti. Başarısız ve atlanan test yoktur. Kayıpsız skaler veri, saat dilimi bölgesi ve DST offset'i, NULL ve boş LOB ayrımı, geçici locator üzerinden BLOB/CLOB/NCLOB geri yazımı doğrulandı. NDJSON kapalı alan sözleşmesi, anahtar bütünlüğü, UTF-8, satır ve toplam payload sınırları uygulanır. Maskeleme payload yazımından önce gerçekleşir ve son metadata değişikliği bütün çıktıyı geçersiz kılar.

VARCHAR2 BYTE taşması ve ulusal karakterlerin surrogate uzunluğu gerçek Oracle kolon metadata bilgisiyle sınandı. CLOB dönüşüm kaybı JDBC yazıcısına enjekte edilerek geri okuma kontrolü doğrulandı. 64 MiB sınırı üretilmiş akış testidir. Gerçek 64 MiB Oracle geri yazımı ve 100.000 kayıt performans kabulü bu kanıta dahil değildir. Hedef önizlemenin maskelenmiş payload kullanımı, önizleme maddesinde ayrıca test edilecektir. Ayrıntılar [payload rehberindedir](payload-format.md).

## Şifreli paket maddesi kanıtı

2026-11-14 tarihinde Java 21 ile `-Poracle-it clean verify` koşumunda 79 birim ve 58 canlı Oracle testi geçti. Üretim kodunu değiştirmeyen ek yinelenen çerçeve testi sonrasında `test` koşumunda 80 birim testi geçti. Başarısız veya atlanan test yoktur. RSA-OAEP-256, A256GCM ve PS256 için Nimbus JOSE+JWT 10.10 kullanılır. Parça başına farklı gerçek AES anahtarı ve IV, kapalı header alanları, GCM sonrasında sınırlı açma, tam manifest imzası ve yerel PKCS12 rol ayrımı doğrulandı.

`.odtp` sabit çerçeveli kapsayıcıdır, ZIP kullanmaz ve paket içinden dosya yolu almaz. Bütün kayıtlar ve LOB'lar doğrulanmadan `VerifiedPackage` verilmez. İndeksli okuma ve LOB akışı şifreli parça özetlerini tekrar kontrol eder. Zaman damgası korunarak yapılan içerik değişikliği de reddedildi. Gerçek Oracle dışa aktarımı, maskeleme, çok parçalı LOB, NULL/boş LOB, başarısız yazım ve mevcut dosyanın korunması test edildi. Yeni anahtar eklenmesi eski paketi bozmadı, eski özel anahtar kaldırılınca paket reddedildi.

Kaynak seçimi, kodlama ve şifreli paket üretimi birlikte çalışır. Hedefte çakışma taraması, karar uygulaması ve veri yükleme henüz yoktur. Şifreli paket kabulü bunların tamamlandığı anlamına gelmez. Ayrıntılar [paket sözleşmesi](package-format.md) ve [anahtar yönetimi](operations/key-management.md) belgelerindedir.

## Hedef önizleme maddesi kanıtı

2026-11-14 tarihinde Java 21 ile temiz `-Poracle-it clean verify` koşumunda 92 birim ve 73 canlı Oracle testi geçti. Başarısız veya atlanan test yoktur. PK ve unique çakışmaları, açık iş anahtarı eşleşmesi, farklı anahtarların farklı hedefleri göstermesi ve farklı kaynakların aynı hedefe yönelmesi ayrılır. Yeni ID düşünülse de diğer unique çakışmaları raporda kalır.

Hedef sorguları tek SCN üzerinden, bind parametreleriyle ve satır kilidi almadan çalışır. Birleşik anahtarlar, kısmi NULL unique tuple, tırnaklı kolonlar, bağımsız unique indeks, CHAR dolgusu ve NLS ayarından bağımsız binary anahtar karşılaştırması gerçek Oracle üzerinde doğrulandı. Diğer pseudo collation eşlemeleri Oracle kuralına göre birim testinde sınandı. Bunlar ayrı bir nonbinary collation veritabanı kabulü değildir.

Şifreli paket ile maskeleme ve LOB karşılaştırması birlikte test edildi. Değişmiş paket, profil, hedef kimliği ve metadata reddedildi. SELECT sınırı gerçek JDBC bağlantısı üzerinde denetlendi ve sequence değeri tüketilmedi. Hedef ön görüntüleri için satır, kayıt ve toplam boyut sınırları uygulanır. Ayrı düşük yetkili hesap ve hacim kabulü halen son maddeye aittir.

Karar dosyası, ilişki bağımlılıklarının karara göre değerlendirilmesi, ID üretimi, yükleme ve CLI henüz tamamlanmadı. Ayrıntılar [önizleme rehberindedir](conflict-preview.md).

## Karar maddesi kanıtı

2026-11-14 tarihinde temiz `-Poracle-it clean verify` koşumunda 126 birim ve 91 canlı Oracle testi geçti. Başarısız veya atlanan test yoktur. Kararların satır ön görüntüsü, SCN, hedef ve gelen referans kataloğuna bağlanması doğrulandı. Test hesabında DBA sözlük görünürlüğü vardır. Yetki reddi sarmalayıcısı ile kısmi keşfin unique anahtar güncellemesine izin vermediği de sınandı.

Gerçek ve mantıksal ilişki grafiği, birleşik unique parent, kısmi NULL FK, açık dışlama ve paylaşılmış parent davranışları test edildi. CHAR uzunlukları farklı olan mantıksal ilişki Oracle JOIN sonucu ile karşılaştırıldı. Planlayıcı gerçek imzalı paket ve canlı önizleme üzerinden 14 senaryoda çalıştı. Aynı hedefe yönelen kaynaklar, açık yeni kayıt kararı, dışlanan parent, NULL izni, dış referanslı ve mantıksal parent anahtarları, eksik veya ek hedef FK ve kaynaklar arasındaki unique çakışmaları sınandı.

Henüz üretilmemiş ortak parent anahtarı çocuk unique çakışmasını gizlemez. Kısmi NULL unique tuple denetlenir, yalnız bütün kolonları NULL olan tuple bu denetimden çıkarılır. Karar codec'i sürüm, kapalı alanlar, yinelenen alanlar, tipler, UTF-8, toplam byte ve satır sınırlarını doğrular. Karar akışı açık dosyaya yazılmaz.

Bu kanıt değişmez karar planına aittir. Gerçek ID tahsisi, dönüşümden sonraki canlı çakışma kontrolü ve yazma sırası sekizinci maddede tamamlanacaktır. Şifreli journal, uygulama ve CLI henüz tamamlanmadı. Mevcut sınırlar [karar modelinde](decision-model.md) açıklanır.

## Eşleme maddesi kanıtı

2026-11-14 tarihinde Java 21 ile temiz `-Poracle-it clean verify` koşumunda 134 birim ve 127 canlı Oracle testi geçti. Başarısız, hatalı veya atlanan test yoktur.

Sequence tahsisi, mevcut parent'ın farklı ID ve unique değerleri, bileşik PK içindeki parent parçası ve grandchild FK dönüşümü doğrulandı. Karma plan fixture hedeflerine gerçekten yazıldı. Önceden bulunan hedef child kaydı aynı kaldı. Identity ve trigger'ın gerçek ID'si RETURNING ile alındı. Geçici BLOB, CLOB ve NCLOB locator kaynakları başarıda ve gerçek unique hatasında kapandı.

Kayıt döngüsü mevcut deferrable FK ertelenerek yazıldı ve IMMEDIATE kontrolünden geçti. Eksik parent içeren ertelenmiş referans son kontrolde reddedildi. Ertelenemeyen döngü ve INSERT sonucunu bekleyen identity döngüsü yazma öncesinde engellendi.

Sequence ile kaynak anahtarını koruma artan, azalan ve farklı adımlı NOCACHE üreteçlerde doğrulandı. Gelecekte üretilecek değerler, cache kullanan koruma isteği ve farklı DEFAULT üreteci reddedildi. Sequence yeniden ayarlanmadı. Oturuma özel sequence keşfi ve reddi de sınandı.

Dönüşmüş FK ve yeni ayrılmış ID nedeniyle oluşan gerçek PK ve unique çakışmaları yazma öncesinde bulundu. Mevcut hedefin kendisi SKIP_REUSE için çakışma sayılmadı. Ön kontrolden sonra JDBC execute sınırında eklenen gerçek duplicate kayıt ORA-00001 üretti ve geçici LOB kaynakları kapandı. Bu hata enjeksiyonu iki ayrı oturumun eşzamanlılık kabulü değildir.

`targetGenerated` alanı DEFAULT ile üretilen ek unique ve audit kolonlarını tanımlar. Gerçek RETURNING sonuçlarıyla child referansı dönüştürüldü. RAW, DATE, TIMESTAMP(9), bölge saat dilimi, NVARCHAR2, NCHAR ve CHAR değerleri sınandı. Kaynak audit değeri hedef alanına sığmasa da hedefte yeni değer üretilebildi. Eski profil ve manifestlerin isteğe bağlı alanı içermemesi doğrulandı, diğer zorunlu alan kontrolleri korunmuştur.

CHAR dolgusunun farklı olması aynı anahtarı değiştirmiş sayılmaz. Ayrılmış eşleme gerçek INSERT sonucuna geçerken bu durum doğrulandı. Gerçek parent kimliği değişirse koruma isteği yine reddedilir. Üretilen unique referans üzerinden döngü ve yeni bağımsız parçası olmayan birleşik anahtar engellendi.

Bu kanıt eşleme ve tek kayıt INSERT bileşenlerine aittir. Bütün aktarım için transaction yöneticisi, UPDATE yürütücüsü, şifreli journal ve kesinti yönetimi sonraki maddelerdir. Büyük hacim ve iki oturumlu yarış kabulü henüz yapılmadı. Ayrıntılar [anahtar eşleme rehberindedir](key-mapping.md).

## Uygulama maddesinin ara kanıtı

`CurrentTargetReader` planın hedef kimliğini ve metadata özetini doğrular. Kaydı eski önizleme SCN değeriyle değil çağıranın transaction görüntüsünden okur. `lockAndVerify` yalnız plandaki UPDATE veya SKIP_REUSE ön görüntüsünü kabul eder. Seçilen değerler ve LOB özetleri değişmişse ya da kayıt silinmişse eski karar engellenir. Kilit, çağıran commit veya rollback yapana kadar korunur.

2026-11-14 hedefli koşumda 134 birim ve 7 canlı Oracle testi geçti. Ayrı bağlantı, doğrulama kilidi tutulurken NOWAIT sorgusunda ORA-00054 aldı. İlk bağlantı rollback yaptıktan sonra ikinci bağlantı satırı kilitleyebildi. Plan dışında tablo veya anahtar şekli, sonradan değiştirilmiş ön görüntü ve autocommit açık oturum reddedildi.

Bu bileşen SERIALIZABLE transaction başlatmaz, DML uygulamaz ve commit yapmaz. Yedi hedefli test bütün transaction maddesinin kabulü değildir.

`OracleUpdateWriter` seçilmiş kolonları doğrulanmış paketten günceller. Hedef PK ve seçilmeyen değerler korunur. `TargetVerifier` yazım sonrasında skaler değerleri ve LOB özetlerini kontrol eder. Yazıcı commit veya rollback yapmaz. Ayrı Oracle oturumu commit edilmemiş güncellemeyi göremez. Değişmiş ön görüntü, paketten farklı değer, seçilmemiş kolon ve ikinci güncelleme reddedilir.

Şifreli günlük, paket şifreleme alanından ayrı PS256 imzası ve RSA-OAEP-256 ile A256GCM kullanır. Çerçeveler çalışma kimliği, sıra ve önceki şifreli içerik özetiyle bağlanır. `force(true)` tamamlanmadan başarılı yazım bildirilmez. Eksik karar, yanlış karar özeti, eksik tahsis veya ön görüntü ve tamamlanmamış sonuçlar READY_TO_COMMIT aşamasına geçişi engeller. Yerel çalışma kaydı aynı paket, hedef ve planın başka çalışma kimliğiyle tekrar başlatılmasını engeller. Kapanış bu kaydı silmez.

2026-11-14 tarihinde `test` koşumunda 160 birim testi geçti. Ardından `-Poracle-it -Dit.test=CurrentTargetReaderIT,OracleUpdateWriterIT verify` koşumunda aynı 160 birim ve 12 hedefli canlı Oracle testi geçti. Hata veya atlama yoktur. Gerçek UPDATE, BLOB, CLOB ve NCLOB son görüntüleri günlükle birlikte çalıştı. READY_TO_COMMIT sonrasında testin açık rollback işlemi eski skaler ve LOB değerlerini geri getirdi. Aynı yerel plan yeniden başlatılamadı.

Bu kanıt bileşen entegrasyonudur. SERIALIZABLE başlatan bütün aktarım motoru, gerçek commit ve commit yanıtı kaybı, tam plan son doğrulaması ve kurtarma okuyucusu henüz tamamlanmadı. Günlük sonunun geçerli çerçeveler halinde silinmesi dış sabitleme kaydı olmadan saptanamaz. Yerel kayıt kaybı veya başka bilgisayarda tekrar çalıştırma için tek uygulama garantisi yoktur. Fiziksel elektrik kesintisi kabulü yapılmadı. Ayrıntılar [günlük sözleşmesindedir](journal-format.md).

## Transaction motorunun ara kanıtı

ApplyEngine ilk hedef SQL olarak SERIALIZABLE transaction başlatır. Önceden aktif transaction reddedilirse çağıranın işi rollback edilmez. Başlangıç komutu başarılı olduktan sonra statement kapanışı hata verirse motor kendi transaction işini geri alır. Bu ayrım önce başarısız testle, sonra düzeltmeyle doğrulandı.

2026-11-14 birleşik hedefli koşumda 160 birim ve 40 canlı Oracle testi geçti. Hata veya atlama yoktur. Motor üzerinden INSERT, UPDATE, SKIP_REUSE, parent ID dönüşümü, gerçek identity ve trigger sonucu, BLOB/CLOB/NCLOB ve ertelenebilir kayıt döngüsü commit edildi. Mevcut hedef çocukları korundu. Aynı hedefe farklı kolon seçimleriyle giden kaynaklar kendi son görüntüleriyle doğrulandı.

İkinci gerçek Oracle oturumu ön kontrolden sonra unique değeri aldı. Motorun transaction işi geri alındı, yarışmayı kazanan diğer oturumun kaydı korundu. Başlangıç SCN sonrasında değişen hedef de reddedildi. Günlük READY_TO_COMMIT yazımı başarısızken commit gönderilmedi. Son kontrol daha önce doğrulanmış kayıttaki sonraki değişikliği yakaladı.

Gerçek commit başarılı olduktan sonra JDBC yanıtı hata olarak enjekte edildi. Motor COMMIT_UNKNOWN verdi, tekrar commit veya rollback çağırmadı. Ayrı oturum gerçek verinin commit edildiğini gördü. Commit yanıtı bilinirken terminal günlük yazımı başarısız olursa COMMITTED ve journalRecorded=false ayrıldı. Rollback yanıt kaybı ROLLBACK_UNKNOWN olarak kaldı. Bunlar JDBC sınırı testleridir, gerçek ağ kesintisi kabulü değildir.

Boş ve ertelenmiş segmentli hedefte ilk SERIALIZABLE INSERT gerçek ORA-08177 üretti. OracleSegmentReadiness bu heap tablo engelini DML ve anahtar tahsisinden önce SELECT ile bildirir. Sonraki koşumda 160 birim ve 4 hedefli Oracle testi geçti. Segmenti hazır hedefe aktarım başarılı oldu, ertelenmiş hedef engellendi ve segmenti NO durumunda kaldı. Ürün DDL çalıştırmadı. Bölümlü depolama ve interval oluşturma bu ek kontrolün kapsamı değildir.

UPDATE trigger üretim politikası `targetGeneratedOnUpdate` ile tamamlandı. Alan isteğe bağlıdır ve eski profillerde false kabul edilir. INSERT üretim izni UPDATE izni vermez. Anahtar, unique, eşleştirme ve ilişki kolonları bu audit iznini kullanamaz. Etkin UPDATE trigger üretimi ve gövde onayı ayrıca gerekir.

2026-11-14 hedefli koşumda 166 birim ve 5 canlı Oracle testi geçti. Hata veya atlama yoktur. Gerçek trigger audit değerini 5 değerinden 6 değerine çıkarırken açık NULL kararı uygulandı. İzin verilmeyen üretim karar aşamasında durdu. Audit alanı operatörün UPDATE listesine alınamadı. Günlükte izin kaynak, hedef ve UPDATE eylemiyle sınırlandı. Sonraki gerçek UPDATE audit değerini yeniden değiştirince son görüntü kontrolü hatayı yakaladı ve test rollback ile ilk veriyi geri getirdi.

2026-11-14 tarihinde Java 21 ile temiz `-Poracle-it clean verify` koşumunda 166 birim ve 167 canlı Oracle testi geçti. Hata veya atlama yoktur. Transaction motoru, güncelleme politikası ve şifreli günlük önceki bütün modüllerle birlikte doğrulandı. Bu koşum hacim, gerçek düşük yetkili hesap, TCPS veya SQL istemcisi kabulü değildir. Çalışan akış ve sonuç sözleşmesi [transaction rehberindedir](transaction-apply.md).

## Kesinti ve uzlaştırma maddesi kanıtı

2026-11-14 tarihinde Java 21 ile temiz `-Poracle-it clean verify` koşumunda 175 birim ve 180 canlı Oracle testi geçti. Hata veya atlama yoktur. RunRecovery tam şifreli zinciri, karar kapsamını ve olay geçişlerini doğrular. Yanlış HEADER kimliği, yinelenen HEADER, geçersiz terminal olay ve kısmi son çerçeve reddedilir. READY_TO_COMMIT terminal kayıt yokken COMMIT_UNKNOWN olarak yorumlanır. APPLYING kendiliğinden geri alınmış sayılmaz.

Reconciler yalnız SELECT ile aynı hedef kimliğinde tek SCN gözlemi yapar. Gerçek commit sonrasında JDBC yanıt hatası, gerçek rollback, açık ve commit edilmemiş UPDATE, sonradan değişmiş metin veya LOB, silinmiş hedef, eksik kolon ve yanlış hedef servis kimliği sınandı. İkinci oturum SCN alındıktan sonra kaydı değiştirse de gözlem aynı görüntüde kaldı. Ön ve son değerler aynıysa commit sonucu çıkarılmadı.

Tam motorun karma INSERT, UPDATE ve SKIP_REUSE planı commit edildi fakat terminal günlük olayı hata verdi. Kurtarma belirsiz çalışma olarak yükledi ve mevcut hedefte sonraki durumu gözledi. Tam motor rollback yaptığında gerçek yeni ID eşlemelerinin hedefte bulunmaması önceki durumla birlikte doğrulandı. Her iki durumda da eski yerel claim tekrar alınamadı. Sonradan silinen çocuk nedeniyle karışık hedef belirsiz kaldı, günlükteki COMMITTED kaydı değiştirilmedi.

Gözlem sonucu commit geçmişi veya otomatik yeniden uygulama izni değildir. Eski LOB içeriği yedeklenmez ve otomatik ters DML yoktur. Fiziksel ağ kesintisi, başka bilgisayarda tek uygulama, dosyanın tarihteki en uzun halinin kanıtı ve işletim sistemi güç kaybı kabulü yapılmış sayılmaz. Kullanım ve sınırlar [kurtarma rehberindedir](operations/recovery.md).

## SQL istemcisi bileşenlerinin ara kanıtı

SqlScriptRenderer bütün aktif kayıtların anahtar tahsislerini ister ve eşlemeleri salt okunur kopyaya sabitler. ScriptArtifact her işlemi doğrulanmış paketten gerektiğinde üretir. Açık veri dosyası oluşturmaz. Mevcut hedef kayıtları gerçek hedef anahtarı sırasıyla kilitlenir ve önizlemedeki değerlerle karşılaştırılır. Betik COMMIT veya başarılı EXIT komutu üretmez.

2026-11-14 hedefli koşumlarda mevcut kayıt ön kontrolünün üç senaryosu, audit son kontrolünün bir senaryosu, karma eşleme ve hata geri almasının iki senaryosu, oturum kimliğinin sekiz senaryosu geçti. Her senaryo SQLPlus 19.33 ve SQLcl 26.2 üzerinde çalıştı. Üç ön kontrol testi önce test profilindeki eksik iş anahtarı nedeniyle durdu. Fixture'a gerçek unique iş anahtarı eklenince geçti. Ürünün doğrulanmış iş eşleşmesi kuralı değiştirilmedi.

Karma plan mevcut parent kaydını yeniden kullandı, başka parent kaydını güncelledi ve üçüncüsü için yeni ID ayırdı. Bileşik çocuk PK ve torun FK değerleri gerçek hedef ID'lerine bağlandı. Mevcut hedef çocuk değişmedi. Sıfır kayıt etkileyen UPDATE hatasında istemci transaction işi geri alındı. Bunlar aynı fixture üzerinde ayrı rollback işlemleriyle yürütülen bileşen testleridir. Kalıcı commit yapan bütün ürün kabulünün yerine geçmez.

UPDATE trigger'ının ilk ürettiği audit değeri okundu ve tipli içerik özetiyle sabitlendi. Aynı transaction içindeki sonraki UPDATE audit değerini değiştirince son kontrol reddetti. Rollback başlangıç değerini geri getirdi. Oturum kimliğinin altı alanından herhangi birinin farklı olması ve native oturumda schema değişmesi iki istemcide de reddedildi.

SqlClientRunner, bütün sabit eşlemelerin kalıcı günlüğü, canlı metadata kontrollerinin tek akışta kullanımı, yerel tekrar uygulama kilidi ve READY_TO_COMMIT sonrasında gözetimli commit henüz tamamlanmadı. SQL istemcisi ile tam aktarım desteği bu kanıtlardan çıkarılamaz. Açık SQL dışa aktarımı ve operatör dağıtımı da beklemektedir. Ayrıntılar [SQL istemcisi rehberindedir](operations/sql-client-mode.md).

2026-11-14 tarihinde Java 21 ile `-Psqlclient-it verify` toplu koşumunda 188 birim ve 40 canlı entegrasyon testi geçti. Hata veya atlama yoktur. Bu koşum SQL istemcisi paketini ve bütün birim testlerini kapsar. Bütün Oracle modüllerinin ayrı regresyon koşumu ve tamamlanmış yürütücünün kabulü değildir. Madde 11 henüz commit ve push ile kapatılmadı.

## SQL yürütücüsünün ilk bütünleşme kanıtı

FIXED_MAPPING olayı tam hedef anahtarını ve referans değerlerini veri yazımından önce kalıcı saklar. Kurtarma okuyucusu bu olayı yazılmış sonuçlardan ayırır. Yeni olay ve önceki bileşenlerle birlikte 2026-11-14 tarihinde 193 birim testi geçti. Bileşik anahtar değişimi, yinelenen veya yanlış kapsamdaki eşleme, eksik sabit eşlemeyle sonuç yazımı ve bekleyen audit alanları sınandı.

SqlClientRunner gerçek SQL oturumunda SERIALIZABLE, kilit, unique ön kontrolü, DML, son görüntü kontrolü ve commit akışını birleştirdi. İlk hedefli koşumda iki istemci üzerinde toplam sekiz canlı senaryo geçti. Sonraki koşumda 18 canlı senaryo geçti. Bunlar gerçek commit, READY günlük hatasında rollback, değişmiş metadata, yeni ID çakışması, ara Oracle ve SP2 hatası, eksik işaret, commit yanıtı kaybı ve terminal günlük hatasını kapsar. Her test ayrı fixture kullanır.

Gerçek commit yapıldıktan sonra uygulama sınırında yanıt hatası verildi. Sonuç COMMIT_UNKNOWN kaldı, ikinci commit veya rollback gönderilmedi. Terminal günlük yazımı başarısızken bilinen COMMITTED sonucu korundu. Kanal kapandıktan sonra rollback yanıtı alınamayan ara hatalar ROLLBACK_UNKNOWN olarak ayrıldı. Fiziksel ağ kesintisi testi yapılmış sayılmaz.

Sonraki testte başarılı commit sonrasında istemci kapatma hatası sonucu örttü. İki istemcide de başarısız koşumla görülen bu hata düzeltildi. Genişletilmiş karma plan, ön görüntü değişimi, kalıcı eşleme dosyası hatası ve son görüntü değişimi koşumu devam etmektedir. Bu ara kanıt madde 11 kapanışı veya bütün ürün kabulü değildir.

## SQL istemcisi toplu doğrulaması

2026-11-14 tarihinde Java 21 ile temiz `-Psqlclient-it -DforkCount=2 clean verify` koşumunda 194 birim ve 73 canlı SQL istemcisi testi geçti. Hata veya atlama yoktur. İki test JVM'i birbirinden bağımsız rastgele fixture nesneleri kullandı. SQLPlus 19.33 ve SQLcl 26.2 üzerinde gözetimli commit, rollback, sabit eşleme günlüğü ve son görüntü kontrolleri birlikte çalıştı.

Karma plan parent yeniden kullanımı, parent güncellemesi, yeni ID, bileşik çocuk anahtarı ve torun FK bağlantılarıyla commit edildi. Mevcut hedef çocuk korundu. Sabit eşleme günlüğü yazılamadığında veri yazılmadı. Değişen ön görüntü, native oturumdaki farklı schema ve son kontrolden önce değişen kayıt reddedildi. Aynı native oturumdaki commit edilmemiş unique çakışması görüldü. UPDATE audit üretimi gerçek trigger sonucuyla günlüğe kaydedildi ve uzlaştırıldı.

Ardından 2026-11-14 tarihinde temiz `-Poracle-it -DforkCount=2 clean verify` koşumunda aynı 194 birim ve 186 canlı Oracle testi geçti. Hata veya atlama yoktur. Mevcut JDBC uygulama, şifreli günlük ve kurtarma akışları yeni sabit eşleme olayıyla birlikte doğrulandı. Açık SQL dışa aktarımı, operatör komutları ve taşınabilir dağıtım madde 12 kapsamındadır. Bu sonuç bütün ürünün son kabulü değildir.

## DBA hazırlığı bekleyen kabul koşulları

Kullanıcı 2026-11-14 tarihinde ayrı CREATE yetkisi olmayan test hesabının ve gerçek TCPS uç noktasının henüz bulunmadığını, DBA tarafından hazırlanacağını bildirdi. Mevcut test hesabı bu iki kabul koşulunu karşılamış sayılmaz. Yerel kabul ayarı şablonu Git dışında tutulur. Kullanıcı veya rol yetkileri ve sunucu ağ yapılandırması değiştirilmedi. Diğer geliştirme ve doğrulama işleri devam eder.
