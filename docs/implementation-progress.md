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
| 11 | SQL*Plus ve SQLcl yolu | Tamamlandı | 43bb8cf commit ve push. Temiz ayrı koşumlarda 194 birim, 73 SQL istemcisi ve 186 Oracle testi geçti |
| 12 | Operatör akışı, dağıtım ve son kabul | Geliştiriliyor | Operatör komutları, etkileşimli karar, açık SQL çıkarma ve runtime dahil geliştirme dağıtımı uygulandı. Güncel ayrı koşumlarda 238 birim, 212 JDBC Oracle ve 110 native test geçti. Dördüncü pakette 15 ayrı süreç ve ardından iki fiziksel kesinti senaryosu geçti. Hacim, DBA hazırlığı ve son artifact kabulü açık |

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

## Operatör komutlarının ilk kanıtı

OperatorConfigLoader kapalı JSON alanlarını, sürümü, boyutu ve UTF-8 girdisini doğrular. OperatorCredentials sırları açık ortam değişkeni eşlemesinden veya gizli konsol girişinden alır. Parola alanı, yinelenen alan, ham kaynak hata metni ve yanlış tür reddedildi. Bu bileşenlerle birlikte 208 birim testi geçti.

Main ve TransferCommands üzerinden inspect, export ve verify gerçek servislere bağlandı. İlk canlı test fixture'ı Path alanlarını Jackson varsayılanıyla file URI olarak yazdığı için iki test doğrulama kodu 2 aldı. Güvenli JShell denemesinde bu dönüşüm doğrudan gözlendi. Ürün yolu gevşetilmedi, fixture dosya yolu sözleşmesine düzeltildi.

Ardından Java 21 ile `-Poracle-it -Dit.test=OperatorWorkflowIT verify` koşumunda 210 birim ve iki canlı komut testi geçti. Hata veya atlama yoktur. Seçili tek kayıt şifreli pakete yazıldı ve bağımsız okuyucuyla aynı değer doğrulandı. Veritabanı parolası sağlanmayan verify komutu başarılı oldu. Bozuk paket reddedildi ve mevcut çıktı korunarak kaynak değişmedi. Açık kayıt ve anahtar parolası komut çıktılarına gelmedi.

Bu kanıt ilk üç komuta aittir. Ayrı süreç başlatma, önizleme ve karar belgelerinin komutlara bağlanması, apply, render-sql, reconcile, report, cleanup, runtime dağıtımı ve son kabul henüz tamamlanmadı. Kullanım sözleşmesi [operatör rehberinde](operations/operator-guide.md) izlenir.

OperatorDocumentStore önizleme, karar ve plan içeriğini dört MiB şifreli parçalara ayırır. Ayrı operatör manifesti, belge amacı, imza, sıralı parça özetleri ve toplam boyut doğrulanmadan okuma akışı açılmaz. Açık geçici dosya oluşturulmaz. Mevcut çıktı, üretici hatası ve boyut taşmasında korunur. Son parça bozulması, yanlış anahtar, belge türü değişimi, veri paketi olarak açma ve doğrulama sonrası zaman damgası korunmuş içerik değişimi reddedildi.

PreviewCodec özgün SCN, metadata, aday görüntüleri, referans kataloğu ve önizleme özetini korur. Bileşik nesne anahtarları JSON alan adına çevrilmez. Başlık ve kayıt satırı başına sekiz MiB sınır vardır. Toplam belge sınırı ayrıca uygulanır. Yanlış metadata, değiştirilmiş ön görüntü, yinelenen kayıt, eksik veya fazla satır, bozuk UTF-8 ve geçersiz sürüm reddedildi.

2026-11-14 tarihinde bu bileşenlerle birlikte `test` koşumunda 218 birim testi geçti. Hata veya atlama yoktur. Şifreli önizlemenin canlı komut akışına bağlanması henüz yapılmadı. Madde 12 tamamlanmadığı için bu değişiklikler henüz commit edilmedi.

## Şifreli önizleme ve rapor komutları

preview ve report komutları gerçek servislere bağlandı. ConflictConsole kaynak kayıt numarasını, tekilleştirilmiş hedef adaylarını ve değişen kolon adlarını verir. Açık anahtar değerleri veya kayıt görüntüsü rapora eklenmez. Paket ve operatör depolarındaki alıcı, imza ve güvenilen gönderen rollerinin RSA modülleri karşılaştırılır. Dosya veya anahtar adını değiştirmek ayrım kontrolünü atlatmaz.

2026-11-14 tarihinde önce yeni preview komutu bulunmadığı için canlı test doğrulama kodu 2 ile başarısız oldu. Uygulama sonrasında `-Poracle-it -Dit.test=OperatorWorkflowIT verify` koşumunda 218 birim ve dört canlı komut testi geçti. Hata veya atlama yoktur. Şifreli önizleme bağımsız okuyucuyla açılıp gerçek ön görüntü kontrol edildi. Sonradan değişen hedefe rağmen veritabanı parolası verilmeyen report özgün SCN ve hash değerini korudu. Aynı paket anahtarlarını operatör deposunda kullanma girişimi hedef bağlantısı ve dosya yazımından önce engellendi. Bozuk önizleme reddedildi.

Karar dosyası, şifreli planın komutlar arasında taşınması ve apply bağlantısı henüz tamamlanmadı. Trigger onay girdisi ve etkileşimli değer inceleme akışı da operatör maddesinde açıktır. Bu koşum bütün ürünün kabulü değildir.

## Açık karar ve şifreli plan komutu

OperatorChoices kayıt ve tekilleştirilmiş aday numaralarını özgün previewHash ile bağlar. Her kayıt için açık seçim ister. Eksik veya yinelenen kayıt, yanlış aday, bilinmeyen alan, tür dönüştürme, geçersiz NULL izni ve yanlış önizleme reddedilir. PlanDocumentCodec önizleme ve karar akışını tam uzunluklu iki bölümde taşır. Bütün açık planı tek byte dizisine veya geçici dosyaya toplamaz. Eksik, fazla veya yanlış uzunluklu bölüm ve uyumsuz karar bağı reddedildi. Bu bileşenlerle birlikte 222 birim testi geçti.

decide komutu eksikken canlı test beklenen doğrulama kodu 2 ile başarısız oldu. Komut bağlandıktan sonra Java 21 ile `-Poracle-it -Dit.test=OperatorWorkflowIT verify` koşumunda 222 birim ve beş canlı komut testi geçti. Hata veya atlama yoktur. Gerçek iş anahtarı eşleşmesinde NOTE güncelleme kararı şifreli plana dönüştü. Plan bağımsız okuyucuyla açıldı, aynı imzalı paketle yeniden kuruldu ve planHash aynı kaldı. Eksik seçim, yanlış previewHash, PK güncellemesi ve yeni ID üretimi tanımlanmamış profilde INSERT_NEW seçimi dosya oluşturmadan reddedildi.

Karar komutuna veritabanı parolası verilmedi. Kaydedilen önizleme yeni SCN ile değiştirilmedi ve veri yazılmadı. apply, çalışma klasörü güvenliği, kalan komutlar, taşınabilir dağıtım ve son kabul halen açıktır. Madde 12 tamamlanmadığı için bu değişiklikler commit edilmedi.

## Operatör çalışma klasörü

OperatorWorkspace yeni klasörü yalnız mevcut operatöre açık izinlerle oluşturur. Var olan işaretsiz klasörü sahiplenmez ve izinlerini düzeltmeye çalışmaz. Kök ve yönetilen alt klasörlerde benzersiz işaret, sahiplik, özel erişim ve bağlantı çözümlemesi denetlenir. Yeni çalışma ayrı UUID klasörü ve sabit journal.odtj yolu alır. Klasör açılması veya kapatılması eski çalışma hakkını silmez.

İlk gerçek Windows testinde Java sağlayıcısının fileKey alanını boş döndürdüğü görüldü. Uygulama klasörleri benzersiz özel işaretlerle izler ve dosya kimliği sağlanıyorsa onu da karşılaştırır. Bu denetim aynı operatör veya yönetici yetkisiyle eşzamanlı dosya değiştirmeye karşı işletim sistemi yalıtımı değildir. Testte SID metnini kullanıcı adı olarak arayan fixture da mevcut üst klasördeki gerçek farklı principal ile düzeltildi.

2026-11-14 tarihinde gerçek NTFS izinleri, kök ve üst yol junction nesneleri, değiştirilmiş işaret, yenilenmiş alt klasör, genişletilmiş izin ve var olan kullanıcı klasörünün korunması sınandı. Beş çalışma klasörü testi dahil toplam 227 birim testi geçti. Hata veya atlama yoktur. JDBC apply komutunun canlı entegrasyon doğrulaması devam eder.

## JDBC uygulama komutunun ilk kanıtı

apply şifreli planı aynı imzalı paketle yeniden kurar ve --confirm-plan değerini gerçek planHash ile karşılaştırır. Bu denetim geçmeden çalışma klasörü veya günlük oluşturulmaz. Kalıcı çalışma hakkı anahtar tahsisinden ve hedef bağlantısından önce alınır. Günlük operatör anahtarlarıyla yazılır ve ApplyEngine yeni hedef bağlantısında çalışır. Bağlantı kapanışında belirsiz commit için ayrıca rollback gönderilmez. Bilinen uygulama sonucu sonraki kaynak kapatma hatasıyla örtülmez, cleanupComplete ayrı raporlanır.

2026-11-14 tarihinde komut eksikken canlı test beklenen doğrulama hatasıyla durdu. Komut bağlandıktan sonra 227 birim ve altı canlı komut testi geçti. Ayrı kaynak ve hedef test tablolarında NOTE güncellemesi commit edildi. Bağımsız günlük okuyucusu COMMITTED durumunu, plan özetini ve gerçek eşlemeyi doğruladı. Yanlış onay ve bozuk plan çalışma klasörü oluşmadan reddedildi. Aynı planın ikinci çalıştırması veritabanı parolası verilmeden engellendi ve ikinci çalışma klasörü oluşmadı. Kaynak kayıtlar korundu.

Bu koşum JDBC komutunun ilk bütünleşmesini kanıtlar. Komut düzeyinde kesinti, yeni ID ile ilişkili kayıtlar, SQL istemcisi seçimi, uzlaştırma, dağıtım ve son kabul henüz tamamlanmış sayılmaz.

## Günlük raporu ve salt okunur uzlaştırma

report --journal bütün günlüğü doğrulayıp hedef, plan, durum ve kayıt sayılarını operatör anahtarlarıyla raporlar. Veritabanı parolası istemez. reconcile aynı doğrulanmış günlüğü mevcut hedefle tek SCN üzerinde karşılaştırır. Çıktıda yalnız kayıt numarası, tablo ve gözlem nedenleri bulunur. Açık anahtar veya kayıt değerleri raporlanmaz. Gözlenen durum commit geçmişinin kanıtı değildir ve reapplyAllowed daima false kalır.

2026-11-14 tarihinde günlük raporu komutu bulunmadığında canlı test beklenen kod 2 ile durdu. Komutlar bağlandıktan sonra 227 birim ve altı genişletilmiş canlı komut testi geçti. Hata veya atlama yoktur. COMMITTED günlük çevrimdışı raporlandı. Değişmemiş hedef OBSERVED_AFTER oldu. Dışarıdan değiştirilen hedef AMBIGUOUS ve çıkış kodu 4 verdi, hedefe yazılmadı. Yeni önizlemeden sonra hedef tekrar değiştirildiğinde apply ROLLED_BACK bildirdi ve diğer işlemin değişikliği korundu. Bozulmuş günlük bağlantı parolası olmadan reddedildi.

Ardından yedi hedefli birim testi ve genişletilmiş bir canlı komut senaryosu geçti. Yalnız başlangıç olayı bulunan geçerli şifreli günlük PREVIEWED olarak raporlandı ve çıkış kodu 4 verdi. Uzlaştırma MISSING_DECISIONS bildirdi. Eksik günlük tamamlanmış işlem veya tekrar uygulama yetkisi sayılmadı. Bu fixture fiziksel bağlantı kesintisi testi değildir.

## SQL istemcisiyle operatör uygulaması

apply komutuna açık jdbc, sqlplus ve sqlcl modları bağlandı. SQL modunda --client zorunludur. Plan onayı gerçek istemci sürüm sorgusundan önce doğrulanır. Kalıcı çalışma hakkı ID tahsisinden önce alınır. Canlı metadata ve referans kataloğu denetlenir, aktif kayıtların anahtarları ayrılır ve mevcut SqlClientRunner şifreli günlükle çalışır. Her kayıt için tüm şifreli planı tekrar özetlemek yerine tahsis aşamasının giriş ve çıkışında belge kontrol edilir. Yerel çalışma kilidi her tahsiste yeniden doğrulanır.

Yeni komut seçenekleri henüz yokken iki gerçek istemci senaryosu beklenen doğrulama hatasıyla durdu. 2026-11-14 tarihinde uygulama sonrasında 227 birim ve iki canlı native komut testi geçti. SQL*Plus 19.33 ve SQLcl 26.2 için ayrı rastgele fixture nesneleri kullanıldı. Parent kök seçimi adlandırılmış ilişki yoluyla çocukları da topladı. Altı kayıt şifreli paketten önizleme, açık seçim, şifreli plan ve native apply zincirinden geçti.

Yeni parent ID'si 100 oldu, mevcut iş anahtarıyla yeniden kullanılan parent 90 ve güncellenen parent 91 kaldı. Çocukların bileşik anahtarları bu gerçek değerlere bağlandı. Hedefte daha önce bulunan çocuk değişmedi. Şifreli günlüğün bağımsız okunmasında COMMITTED, altı sabit eşleme ve altı sonuç doğrulandı. Veritabanı parolası sağlanmadan yapılan tekrar uygulama girişimi engellendi. Ardından sequence üzerinden okunan 101 değeri bu denemenin yeni anahtar tüketmediğini gösterdi.

Native komut testleri sqlclient-it profilinin kapsamına eklendi. Normal oracle-it profili SQL istemcisi gerektiren testleri dışlamaya devam eder. SQL istemcilerindeki bileşen hata enjeksiyonları önceki maddede doğrulanmış olsa da komut düzeyindeki bütün kesinti ve son kabul koşulları bu iki başarılı senaryoyla tamamlanmış sayılmaz.

Ardından yedi hedefli birim ve sekiz canlı komut senaryosu birlikte geçti. JDBC akışı ve iki native istemci aynı kaynak sürümü üzerinde doğrulandı. Native yolda yanlış plan onayı, var olmayan istemci yolu verilse bile istemci açılmadan ve workspace oluşmadan reddedildi. Kaynak parent ve child kayıtları, ilgisiz hedef parent ve mevcut hedef child korundu.

## Onaylı çalışma temizliği

WorkspaceCleanup en fazla yüz farklı çalışma kimliğini alır. Bütün günlükleri imza ve olay zinciriyle doğrular. Yalnız COMMITTED veya ROLLED_BACK durumları planlanır. Temizlik özeti çalışma kapsamını, UUID değerlerini, klasör işaretlerini ve şifreli günlük içeriklerini bağlar. execute aynı özeti ister ve silmeden önce bütün seçimi yeniden doğrular. Sadece journal.odtj, .odt-directory ve boş UUID klasörü silinir. Özyinelemeli silme yoktur. İşletim sistemi hatasında tamamen silinen çalışmalar ile kısmen silinmiş olabilecek çalışma ayrı raporlanır.

İlk testte değişmez Java listesindeki contains(null) çağrısı NullPointerException üretti. Aynı davranış yerel JShell ile doğrulandı ve null kontrolü stream üzerinden düzeltildi. Ardından dokuz hedefli dosya testi geçti. Eksik, belirsiz, açık ve bozulmuş günlükler, onay sonrası değişmiş içerik ve ek anahtar dosyası silinmedi. Claims ve anahtar dosyası korundu. Eklenen junction sonrası değiştirilmiş çalışma klasörü ve başka UUID altına kopyalanmış geçerli günlük de reddedildi.

OperatorWorkspace.openExisting eksik kök oluşturmaz. inspectRun çalışma altındaki özel erişimi, klasör işaretini ve günlük yolunu doğrular. Yeni cleanup komutu önce maskeleme gerektirmeyen UUID ve durum listesiyle cleanupHash döndürür. Açık --confirm-cleanup eşleşmeden silme başlamaz. Komutun gerçek aktarım sonrası temizlik ve kalıcı tekrar uygulama koruması testi devam etmektedir.

cleanup komutu eksikken on üç hedefli birim testi geçti ve canlı senaryo beklenen komut doğrulama hatasıyla durdu. Komut bağlandıktan sonra 2026-11-14 tarihinde 233 birim ve altı canlı komut testi geçti. Hata veya atlama yoktur. Temizlik önizlemesi günlüğü korudu. Yanlış onay hiçbir dosya silmedi. Doğru onay seçilen COMMITTED günlüğünü ve klasörünü sildi. Ayrı ROLLED_BACK çalışma günlüğü ve operatör anahtar deposu korundu. Silinen çalışmanın planı kalıcı claim sayesinde tekrar uygulanamadı. Temizlik için veritabanı parolası verilmedi ve hedefteki son değer değişmedi.

## Java dahil taşınabilir geliştirme paketi

Temurin 21.0.13+9 Windows x64 arşivi resmî Adoptium API kaydıyla doğrulandı. SHA-256 değeri a4dbaa05fca4bd89d84584e58c459bd732efebb1722af80ab13c6516832004f9 olan arşiv proje içindeki yerel araç alanına indirildi. Sistem Java kurulumu değiştirilmedi. Dağıtım kaynak tanımı, Build-Portable.ps1, odt.cmd ve geliştirme paketi README dosyası eklendi. Runtime tanımının alanları [dağıtım rehberinde](operations/portable-distribution.md) açıklanır.

Paketleme yeni Maven çıktı klasörü kullanır, birim testlerini çalıştırır ve yalnız runtime bağımlılıklarını kopyalar. CycloneDX 1.6 SBOM üretir. Doğrulanmış arşivden jlink runtime oluşturur. Java legal dosyaları, üretici NOTICE dosyası ve JAR içindeki lisanslar korunur. Manifest bütün teslim dosyalarını ve kaynak ağacını özetler. ZIP ayrıca SHA-256 dosyası alır. Mevcut çıktı değiştirilmez, hatalı arşiv açılmaz ve otomatik silme yapılmaz.

Başlatıcı kendi Java yolunu kullanır ve devralınmış Java seçeneklerini yalnız alt süreç ortamında temizler. İlk dağıtım testleri başlatıcı ve manifest eksikliğiyle başarısız oldu. İlk paket 233 birim testinden sonra üretildi. ZIP açılarak yapılan testte yardım ve gerçek export/verify geçti. Envanter testi jdk.localedata klasörünü .local ile karıştırdı. Tam yol parçası karşılaştırmasına düzeltildikten sonra üç dağıtım ve iki native komut senaryosu geçti.

İkinci paket taze Maven derleme klasörüyle üretildi ve 233 birim testi geçti. Paketleme betiğinin mevcut ZIP'i koruduğu ve yanlış runtime arşivinde çıktı oluşturmadığı ayrıca doğrulandı. İkinci ZIP boşluk içeren klasöre açıldı. 2026-11-14 tarihinde iki hedefli birim ve on bir ayrı süreç senaryosu geçti. Her ürün komutu kendi odt.cmd sürecinden çalıştı. PATH ve JAVA_HOME geçersiz konumlara ayarlandı, hatalı Java seçenekleri başlatıcı tarafından temizlendi. JDBC uygulama, rapor, uzlaştırma, temizlik, iki SQL istemcisinde karma karar ve gerçek ID eşlemesi tamamlandı. 428 dosyanın ve 11 SBOM bağımlılığının özetleri denetlendi.

Bu geliştirme artifact'ı 70.850.136 bayt ve SHA-256 57f90f422b7204bbf5caea7314d52f1b451a0c4d4ef79fac23d195652ef762bb değerindedir. Kaynak ağacı dirty ve releaseCandidate false durumundadır. Dağıtım rehberi daha sonra güncellendiği için bu ZIP son kaynak teslimi olarak kullanılamaz. Windows NT sürüm kaydı 10.0.26300.0, runtime Temurin 21.0.13+9-LTS, gerçek native istemciler SQL*Plus 19.33 ve SQLcl 26.2 oldu. Yüksek hacim, gerçek TCPS, CREATE yetkisiz hesap, etkileşimli karar ve açık SQL çıkarma dahil kalan kapsam tamamlanmadı. Madde 12 açık kalır.

## 2026-11-14 trigger inceleme ve bağlı operatör onayı

review-triggers komutu doğrulanmış paketin hedef tablolarındaki trigger gövdesini ve tam kaynak tanımını açık inceleme için gösterir. Kaynak görünürlüğü, etkinlik, yazılan kolonlar ve özetler raporlanır. Onay şablonu boş seçimle üretilir. preview için isteğe bağlı --approved-triggers dosyası eklendi. Kapalı UTF-8 JSON sözleşmesi bir MiB ile sınırlıdır. Onay paket ve güncel hedef metadata özetine bağlıdır. Eksik gerekli onay, ilgisiz veya yinelenmiş hash, yanlış tür, fazla alan ve eski kapsam reddedilir. Kabul edilen onaylar mevcut şifreli önizleme ve plan zincirinde korunur.

İlk canlı komut testi review-triggers eksikliğiyle beklenen şekilde başarısız oldu. Uygulama sonrası geçti. Metadata incelemesinde mevcut gövde özetinin WHEN ve FOLLOWS değişikliklerini dışarıda bıraktığı görüldü. Yeni gerçek Oracle testi WHEN değişikliğinde aynı özet üretildiğini göstererek başarısız oldu. Özet sürümlü ve uzunlukla çerçevelenmiş biçimde tablo bağına, trigger kimliğine, türüne, olayına, gövdesine ve ALL_SOURCE tam tanımına bağlandı. bodyHash alan adı korundu. Tam kaynak görünmüyorsa etkin trigger onaylanamaz. Kod başka nesnelerdeki çağrılan yordamları otomatik incelemez. DDL kilidi ve bağımsız yan etkiler için geri alma güvencesi verilmez.

Genişletilmiş komut testi eski onayla önizlemeyi ve trigger değiştikten sonra eski planla yazımı reddetti. Yeni inceleme ve açık onay sonrası INSERT_PRESERVE commit edildi ve hedef değer bağımsız SELECT ile doğrulandı. Maskeli raporda kayıt değeri veya trigger gövdesi bulunmadı. WHEN ve FOLLOWS değişiklikleri ayrı gerçek metadata testiyle doğrulandı.

Temurin 21.0.13+9 üzerinde 2026-11-14 12:02 koşumu 233 birim ve 194 canlı Oracle testiyle geçti. Hata ve atlama olmadı. Kanıt dosyası .local/operator-trigger-oracle-regression.log, komut -Poracle-it -DforkCount=2 verify oldu. Önceki taşınabilir geliştirme ZIP'i bu yeni komutları içermez. Son dağıtım yeniden üretilecektir. Madde 12 ve diğer kabul koşulları açık kalır.

Aynı değişiklikler için 2026-11-14 12:10 native regresyonu da geçti. -Psqlclient-it -Dtest=MainTest -DforkCount=2 verify koşumu iki hedefli birim ve 75 gerçek SQL istemcisi testi çalıştırdı. Hata ve atlama yoktur. SQL*Plus 19.33 ve SQLcl 26.2 üzerinde karma karar, ID eşlemesi, hedef kimliği, satır görüntüsü ve yürütücü hata senaryoları geçti. Kanıt .local/operator-trigger-native-regression.log dosyasındadır. Canlı salt okunur sürüm sorgusu Oracle sunucusunu 19.3.0.0.0, JDBC sürücüsünü 23.26.4.0.0 olarak bildirdi. Bu değerlerle eksik uyumluluk belgesi oluşturuldu. Patch envanteri veya başka Oracle sürümleri doğrulanmış sayılmadı.

## 2026-11-14 etkileşimli karar ve gerçek konsol doğrulaması

--interactive true ve pozitif --revision seçenekleri decide komutuna eklendi. Dosya seçimi ve konsol seçimi aynı aday ile kolon çözümünü kullanır. Başlangıç kararları boştur. Yirmi kayıtlık sayfa, tek kayıt ayrıntısı, beş eylem, seçim değiştirme ve temizleme vardır. Tek kolonun açık gösterimi ayrıca SHOW ve kayıt numarası onayı ister. Skaler görünüm 256 Unicode kod noktasıyla sınırlıdır. LOB yalnız uzunluk ve özetle gösterilir. Kontrol karakterleri JSON içinde kaçırılır. Açık değer normal komut sonuç raporuna eklenmez.

finish bütün kayıtları mevcut karar motoruyla doğrular. Eksik karar, NULL izni ve dışlanan parent ile aktif child bağı çözülmeden plan hazırlanmaz. Hedef, eylem ve ilişki özeti gösterildikten sonra tam planHash istenir. Yanlış onayda dosya oluşmaz. quit veya EOF iptal eder. Bu komut DB bağlantısı, ID tahsisi veya DML yapmaz. Onaylı şifreli plan ayrıca apply ile uygulanır.

İlk test yeni konsol arabirimi eksikliğiyle derlenmedi. Arabirim ve akış eklendikten sonraki koşumda fixture'ın instance TempDir alanının BeforeAll sırasında hazır olmadığı görüldü. Mevcut OperatorWorkflowIT örüntüsündeki statik TempDir düzenine geçildi. İki canlı etkileşimli senaryo geçti. Genişletilmiş koşum 233 birim ve dokuz canlı komut senaryosuyla başarılı oldu. 46 kayıt üç sayfada incelendi. Beş karar türü, NULL izni, EXCLUDED_PARENT engeli, yanlış onay, seçim temizleme, iptal, EOF, geçersiz girdi, gerçek konsol yokluğu ve uzun giriş sınandı. Unicode ve kontrol karakteri içeren değer doğru kesildi ve bağımsız hedef SELECT sonucu tam değerle eşleşti. Yeni parent ID 100 oldu ve child 100'e bağlandı. Hedefteki ilgisiz ve tekrar kullanılan kayıtlar korundu.

Gerçek Windows konsolundaki ilk kabul, planı doğruladı ancak Java Console IBM857 kodlaması Türkçe ve emojiyi bozdu. Yalnız stdout.encoding özelliğinin bu Console kodlamasını değiştirmediği küçük gerçek süreç deneyiyle görüldü. Konsol 65001 olduğunda Türkçe ve emoji doğru gösterildi. odt.cmd etkin kod sayfasını Java öncesinde 65001 yapacak ve normal çıkışta eski aktif sayfayı geri yükleyecek biçimde değiştirildi. Uygulama çıkış kodu korunur. Kalıcı kullanıcı ayarı değiştirilmez.

Yeni taşınabilir geliştirme paketi ayrı derleme klasöründe 233 birim testiyle üretildi. ZIP özeti 5bfa2565009b047ebc31a73af3748641eb2d5caabee6759985b0dde1fbc1f8a9, boyutu 70.881.293 bayttır. Manifest 430 dosya ve SBOM 11 runtime bağımlılığı içerir. ZIP yeni ve boşluk içeren klasöre açıldı. Gerçek konsol kabulünde ürün ayrı odt.cmd sürecinde çalıştı. Alt süreç PATH ve JAVA_HOME geçersiz konumlara ayarlandı, veritabanı parolası verilmedi. Türkçe ve emoji doğru gösterildi, tam onayla şifreli plan oluştu ve bağımsız okuyucuyla doğrulandı. Hedef boş kaldı ve çalışma klasörü oluşmadı. Ayrı iptal koşumu dosya oluşturmadı. Her iki koşumda aktif kod sayfası 857'den geçici UTF-8'e geçti ve sonunda 857'ye döndü. Geçersiz komutta çıkış kodu 2 de korunarak aynı geri yükleme doğrulandı.

InteractiveConsoleAcceptance test yardımcı sınıfı bu gerçek konsol akışını tekrar hazırlamak için eklendi. Bu bir CI test atlama yöntemi değildir. İnsan veya PTY girdisi bekleyen ayrı kabul aracıdır. Ham fixture kodu ve anahtarlar dağıtıma girmez. Yeni paket halen releaseCandidate false ve kaynak ağacı dirty durumundadır. Son kabul, açık SQL çıkarma, yüksek hacim, bağımsız inceleme ve DBA hazırlıkları tamamlanmadı. Madde 12 açık kalır.


2026-11-14 12:39 ayrı süreç regresyonu altı hedefli birim ve on iki canlı paket senaryosuyla geçti. Hata ve atlama yoktur. Üçüncü ZIP'teki her ürün komutu ayrı odt.cmd sürecinde yürütüldü. Altı temel iş akışı, üç paket envanteri ve runtime testi, iki gerçek native aktarım ve bir geniş trigger onay akışı tamamlandı. Kanıt .local/operator-interactive-portable-regression.log dosyasındadır. Etkileşimli kararın gerçek konsol onay ve iptali ayrı manuel PTY kabulüyle doğrulandı. Sonraki belge ve açıklama düzenlemeleri nedeniyle üçüncü ZIP son kaynak teslimi olarak gösterilmez.

## 2026-11-14 hacim kabulü ve toplu kaynak okuması

Hacim kabulü için ayrı volume-it profili eklendi. Test JVM'i 512 MiB heap sınırı ve tek fork ile çalışır. Aşama süreleri ile 25 ms aralıklı heap örnekleri benzersiz JSON raporlarına yazılır. Bu ölçüm işletim sistemi RSS değeri değildir. Standart Oracle ve native test profilleri hacim testlerinin yerine geçmez.

Gerçek 64 MiB BLOB ile ilk dışa aktarım başarılı oldu. İlk testte sıkıştırılmış dosyanın ham veriden büyük olması beklentisi yanlıştı. Kontrol açılmış payload boyutu üzerinden düzeltildi. Tekrarlanan SecureFile senaryolarında export, verify, preview ve decide geçti. UPDATE sonrası yeniden okumada IO_FAILED oluştu ve motor ROLLED_BACK ile journalRecorded true döndürdü. Geçici tanı kaydı hatayı CurrentTargetReader üzerinden OracleBlobInputStream okumasına daralttı. Bu tanı kodu kaynaktan çıkarıldı.

Üründen bağımsız 1 MiB deneyleri SecureFile ve SERIALIZABLE altında güncelleme sonrası ORA-01555 üretti. FOR UPDATE, doğrudan JDBC veri akışı, önceden hazırlanmış geçici LOB ve commit edilmiş başka kayıttan SQL ile LOB kopyası sorunu gidermedi. Sunucu tarafında DBMS_LOB.SUBSTR ile de aynı hata görüldü. BasicFile ile SERIALIZABLE ve SecureFile ile READ COMMITTED kontrol deneyleri geçti. Ürünün izolasyonu değiştirilmedi. Gerçek V$VERSION BANNER_FULL sonucu 19.3.0.0.0 oldu. DBA_REGISTRY_SQLPATCH sorgusunda sıfır kayıt görüldü. Bu sonuç Oracle Home patch envanteri değildir. Deney ve DBA inceleme kapsamı operations/lob-isolation.md içinde kayıtlıdır.

100.000 kayıtlık ilk tam aktarım denemesi dışa aktarım aşamasında durduruldu. Her kayıt için ayrı AS OF SCN sorgusu açılıyordu. Salt okunur cursor incelemesinde iki SQL_ID için 11.597 cursor kaydı ve 8.191 en büyük child numarası gözlendi. Bu anlık değer toplam işlem sayısı veya kesin hız ölçümü değildir. Yalnız bu koşumun test JVM'i doğrulanarak kapatıldı. Yerel profil ve kaynak ile hedef fixture durumları doğrulandıktan sonra yalnız o koşumun iki tablosu kaldırıldı. Hedefte önceden bulunan tek kontrol kaydı değişmemişti. Kesilen koşum başarılı kabul sayılmadı.

Kaynak payload okuması aynı tablodan en fazla 128 seçili anahtar ve toplam 1000 anahtar bind değeriyle gruplandırıldı. Birleşik anahtarlar, tipli bind değerleri ve özgün SCN korunur. Gerçek dönen anahtar seçili kapsamda olmalı, tekrarlanmamalı ve grubun bütün kayıtları okunmalıdır. Eksik veya beklenmeyen kayıt kısmi paketi geçersiz kılar. LOB ve maskeleme işlemleri satır akışında kalır. Tek kayıt API'si korunur.

Yeni PayloadBatchIT önce 513 kayıt için 513 payload sorgusu açıldığı için başarısız oldu. Düzenlemeden sonra sorgu sayısı sınırı, birleşik NUMBER ve CHAR anahtarı, seçim sonrası başka bağlantıdan yapılan değişiklikler ve LOB değerleri doğrulandı. 2026-11-14 13:19 hedefli koşumu iki birim ve 25 Oracle testiyle geçti. Kanıt .local/payload-batch-green.log dosyasındadır.

2026-11-14 13:20 koşumunda 100.000 kayıt dışa aktarma kabulü geçti. Export 21.385 ms, verify 2.274 ms ve bağımsız paket okuması 5.754 ms sürdü. Her anahtar ve değer doğrulandı. Kaynağa 100.001'inci kayıt eklendiğinde yeni paket yayımlanmadı ve hedef kontrol kaydı korundu. Şifreli paket 1.504.066 bayttı. Örneklenen en yüksek Java heap kullanımı 255.734.184 bayt oldu. Kanıt .local/volume-rows-batched-export.log ve target/volume-reports/rows-100k-export-44f001d7-e921-449e-8418-452251319f11.json dosyalarıdır. Bu sonuç 100.000 kayıt hedef önizlemesi, karar üretimi, yükleme veya uzlaştırma başarısı değildir.

Ayrı 64 MiB BasicFile koşumu 13:25 tarihinde ORACLE_8177 ve ROLLED_BACK ile sonuçlandı. Bağımsız JDBC okuması eski hedef içeriğinin SHA-256 değerini doğruladı. rollbackReadbackVerified true, passed false kaydedildi. Büyük LOB kabulü geçmedi. 13:27 tarihli VolumeLobIsolationIT koşumunda üç küçük senaryodan ikisi geçti. SecureFile ile SERIALIZABLE senaryosu ORA-01555 nedeniyle başarısız kaldı ve rollback sonrası eski baytlar doğrulandı. Kanıtlar .local/volume-lob-basicfile.log ve .local/volume-lob-isolation-matrix.log dosyalarıdır. Pozitif kabul beklentisi başarısızlığı gizlemek için değiştirilmedi.

CREATE yetkisiz hesap ve gerçek TCPS ortamı DBA hazırlığı bekliyor. Yüksek hacimli hedef akışı, büyük LOB sorunu, bağımsız inceleme, açık SQL çıkarma ve son dağıtım kabulü tamamlanmadı. Madde 12 açık kalır.

## 2026-11-14 hedef önizlemesinde toplu sayısal anahtar okuması

Kaynak gruplama değişikliğinin tam regresyonu 13:35 tarihinde 233 birim ve 197 Oracle testiyle geçti. Kanıt .local/operator-batched-source-oracle-regression.log dosyasıdır. Bu koşum yeni hedef gruplama değişikliğinden öncedir.

ConflictBatchIT, 257 gerçek birleşik sayısal anahtarlı kayıtta önce 771 hedef sorgusu açıldığı için başarısız oldu. Aday kimlikleri, eski hedef değerleri ve BLOB özetleri bu ilk koşumda doğruydu. Kayıt başına sorgu sorunu .local/conflict-batch-red.log ile kaydedildi.

ConflictScanner aynı tablodan en fazla 64 kayıt ve tipli JSON gösteriminde dört MiB büyüklükte gruplar oluşturur. Tek büyük kayıt kendi satır sınırıyla işlenir. TargetSnapshotReader bütün çakışma kuralları aynı dolu NUMBER PK kolonlarına dayanıyorsa grubu tek sorguda karşılaştırır. En fazla 1000 anahtar bind değeri kullanır. Birleşik anahtar eşitliği Oracle tarafında hesaplanır. PK, unique indeks ve iş anahtarı kanıtları ayrı kalır. Diğer unique kolonları, metin anahtarları ve desteklenen diğer biçimler önceki kayıt bazındaki yoldan geçer. Kapsam, tip, üretilen kolon, LOB ve ön görüntü sınırları korunur.

13:38 hedefli koşum iki birim ve 17 Oracle testiyle geçti. Gerçek hedef ilk aday sorgusundan önce başka bağlantıda değiştirildi. Bütün gruplarda özgün SCN değerleri ve LOB özetleri korundu. 257 kayıt için sorgu sayısı en fazla sekiz koşulunu sağladı. Kanıt .local/conflict-batch-green.log dosyasıdır. Sonradan eklenen üretilen sayısal anahtar, boyut sınırı ve toplu kısmi NULL ile CHAR senaryoları tam regresyonla ayrıca çalıştırılacaktır.

13:41 hacim koşumunda 100.000 kayıt için dışa aktarma, doğrulama, önizleme ve açık INSERT_PRESERVE karar planı geçti. Şifreli önizleme belgesi bağımsız açıldı. Her kaynak kimliği, aday bulunmaması ve değişiklik listesinin boş olması doğrulandı. Hedefteki tek kontrol kaydı korundu. Önizleme 36.926 ms, karar planı 12.983 ms sürdü. 512 MiB heap sınırında örneklenen en yüksek kullanım 523.013.120 bayt oldu. Bu değer sınıra yakındır ve tam uygulamanın bellek kabulü değildir. Kanıt .local/volume-rows-batched-plan.log ve target/volume-reports/rows-100k-plan-9ff4d0d7-cc77-4b55-9378-d108ff55af64.json dosyalarıdır.

VolumeRowsOperatorIT dışa aktarım, karar planı ve gerçek uygulamayı ayrı senaryolarla ayırır. PLAN senaryosu hedefe yazmaz. Tam uygulama ve uzlaştırma halen açık kabul maddeleridir.

13:48 tam regresyonu 233 birim ve 200 Oracle testiyle geçti. Hata, test hatası veya atlama yoktur. Komut ./mvnw.cmd -B -Poracle-it -DforkCount=2 verify oldu. Kanıt .local/operator-batched-preview-oracle-regression.log dosyasıdır. Yeni gruplama, kısmi NULL ile CHAR geri dönüş yolu, geçersiz sayısal değer ve ön görüntü boyutu testleri bu koşuma dahildir. Bu profil hacim, native istemci veya taşınabilir son artifact kabulünün yerine geçmez. Kaynak ve belge değişikliklerinde korunan bağlantı sırları bulunmadı. Son kabul maddesi tamamlanmadığından bu çalışma henüz madde tamamlandı olarak işaretlenmedi.

## 2026-11-16 sayısal serialization incelemesi ve kabul kapsamı

Önceki gerçek 100.000 kayıt tam koşumu 2026-11-14 13:57 tarihinde ORACLE_8177 ile ROLLED_BACK döndürdü. journalRecorded ve cleanupComplete true oldu. Ayrı hedef okuması yalnız başlangıç kontrol kaydını buldu. Apply 350.885 ms sürdü. Örneklenen heap 531.637.168 bayt oldu. Bu değer 512 MiB sınırına yakındır. Kanıt .local/volume-rows-batched-transfer.log ve target/volume-reports/rows-100k-transfer-aa253c5b-3a24-4ab2-9267-103752fb4b3c.json dosyalarıdır. Başarılı kapasite kabulü sayılmadı.

Ürün dışındaki küçük deneyde SEGMENT_CREATED YES olan iki NUMBER kolonlu tablo 578 başarılı INSERT sonrasında ORA-08177 verdi. Yalnız fixture tablosunun INITRANS değeri 3 yapıldığında aynı sonuç görüldü. Bu değişiklik ürüne veya iş tablolarına uygulanmadı. 2026-11-16 tarihli VolumeScalarIsolationIT üç senaryoyu formal test olarak çalıştırdı. Yeni tablo ve SERIALIZABLE senaryosu aynı 578 kayıt sonrasında başarısız oldu. Önceden 1000 kayıt yazılıp commit edilmiş ve DELETE ile boşaltılmış fixture ile SERIALIZABLE kontrolü geçti. Yeni tablo ve READ COMMITTED kontrolü de geçti. Her durumda rollback sonrası ikinci bağlantıdan eski kontrol kaydı doğrulandı. Koşum iki Main birim testi ve üç gerçek Oracle senaryosu içerdi. İki senaryo geçti, biri başarısız kaldı. Kanıt .local/volume-scalar-isolation-matrix.log dosyasıdır. Başarısız test beklenen exception olarak değiştirilmedi.

Bu sonuçlar blok hazırlığına ilişkin hipotezi daraltır. Kesin Oracle kök nedeni veya patch çözümü kanıtlanmadı. Önceden kullanılan bloklarla daha büyük ayrı kontrol deneyi devam ediyor. Deney ürünün hedefte ek hazırlık veya kurulum gerektirmediği kabulünü kapatmaz. Bulgular operations/scalar-isolation.md içinde, on iki kabul koşulunun kanıt ve eksikleri operations/acceptance-status.md içinde izlenir.

OperatorTargetIdentityIT gerçek Oracle'a bağlanıp geçerli imzalı fakat farklı veritabanı kimliğine bağlı bir planı reddetti. Hedefteki eski değer, boş tahsis ve eşleme listesi, ROLLED_BACK günlük durumu ve kalıcı tekrar koruması doğrulandı. Bu test ayrı gerçek ikinci veritabanı kullanmaz. Önizleme kimliği yalnız test yardımcısında değiştirilir ve hash ile imza bağları yeniden kurulur. 2026-11-14 13:56 koşumu iki Main birim testi ve bir Oracle kabul testiyle geçti. Kanıt .local/operator-wrong-identity-acceptance.log dosyasıdır.

2026-11-16 01:21 hedefli koşum iki Main birim ve iki gerçek Oracle kabul testiyle geçti. OperatorUnknownCommitIT gerçek commit gerçekleştikten sonra JDBC sınırında yanıt kaybı enjekte etti. Motor COMMIT_UNKNOWN, tek commit ve sıfır rollback verdi. Ardından operatör report komutu kod 4 ile belirsiz durumu gösterdi. reconcile hedefte OBSERVED_AFTER buldu fakat commitProvenByObservation false ve kod 4 kaldı. Aynı plan veritabanı parolası sağlanmadan tekrar uygulanamadı. Cleanup belirsiz çalışmayı reddetti. Günlük baytları ve anahtar dosyası korundu, hedefteki iki kayıt bağımsız okundu. Bu test fiziksel ağ veya süreç kesintisi değildir. Kanıt .local/operator-recovery-acceptance.log dosyasıdır. Ürün kaynağında bu test için hata enjeksiyon API'si eklenmedi.

## 2026-11-16 SQL içinde skaler görüntü denetimi

Açık SQL çıktısının veri koruması için SqlImageGuard bileşeni eklendi. Beklenen skaler değerleri metadata kolon tipinde değişkenlere alır. Gerçek hedefi doğrulanmış benzersiz anahtarla okur ve istenirse FOR UPDATE WAIT 30 ile kilitler. NULL yönü, sayısal değer, RAW uzunluğu ve baytları, tarih ile timestamp hassasiyeti ve saat dilimi kimliği Oracle bloğunda karşılaştırılır. Metin, 128 Unicode karakterlik parçalarla AL16UTF16 baytlarına çevrilir. Oturum NLS karşılaştırması harf farkını gizleyemez. CHAR ve NCHAR hedef dolgusuyla değerlendirilir. Bir fark ODT_IMAGE_CHANGED hatası yükseltir. Blok veri yazmaz veya commit yapmaz. Bir MiB blok ve 2000 UTF-8 bayt satır sınırı uygulanır.

Yeni test önce SqlImageGuard sınıfı olmadığı için derlenmedi. Bileşen eklendikten sonra ilk gerçek Oracle kontrolü geçti. Genişletilmiş koşumda 233 birim ve iki Oracle görüntü testi geçti. NUMBER, NULL, Türkçe metin, emoji, ampersand ve tırnak, uzun NVARCHAR2, NCHAR dolgusu, RAW uzunluğu, DATE, dokuz basamaklı timestamp ve bölge kimliği kontrol edildi. Kanıt .local/sql-image-guard-red.log, .local/sql-image-guard-green.log ve .local/sql-image-guard-scalar-regression.log dosyalarıdır. Genişletilmiş koşum 2026-11-16 01:27 tarihinde bitti.

Bu bileşen henüz operatör render-sql komutuna bağlanmadı. Tam bağımsız betik için hedef metadata koruması, sabit eşlemenin kalıcı yazımı, audit üretiminin son kontrolü, dosya erişimi ve elle commit sınırları halen geliştirme kapsamındadır. Bileşen testi bağımsız betik veya son dağıtım kabulü sayılmaz.

Önceden kullanılan bloklarla ürün dışı 100.000 tekil INSERT deneyi 637.400 ms içinde tamamlandı. Rollback sonrasında ikinci bağlantı eski kontrol kaydını doğruladı. Canlı deney oturumu normal sonlandı ve kendi fixture'ını temizledi. Bu başarı ürün aktarımı veya journal kapasitesi olarak kaydedilmedi. Ayrıntılar operations/scalar-isolation.md içindedir.

2026-11-16 01:28 native koşumunda iki Main birim ve dört canlı senaryo geçti. SqlClientImageGuardIT gerçek SQLPlus ve SQLcl süreçlerinde uzun ulusal metni kabul etti ve NLS ayarına rağmen tek harf farkını reddetti. İki doğrudan Oracle görüntü testi aynı koşumda tekrar geçti. Hedef değeri bağımsız sorguyla korundu. Kanıt .local/sql-image-guard-native.log dosyasıdır. Bu koşum tüm native aktarım regresyonunun veya render-sql komutunun tamamlandığı anlamına gelmez.

## 2026-11-16 SQL nesne tanımı kontrolü

SqlObjectGuard yalnız TABLE, INDEX ve TRIGGER için mevcut DBMS_METADATA tanımını alır. Kendi OPEN ve DDL transform handle'ını kullanır. Oturum SESSION_TRANSFORM ayarını değiştirmez. TABLE ve INDEX için fiziksel segment ayrıntıları çıkarılır. Tanımın Oracle karakter uzunluğu ve her 500 karakterlik parçasının SHA-256 değeri Oracle içinde hesaplanır. SQL bloğu aynı dönüşümü tekrar alıp uzunluk ve özetleri karşılaştırır. Bir fark ODT_OBJECT_CHANGED hatası üretir. Blok DDL çalıştırmaz ve commit yapmaz. Metadata CLOB'u ve handle kullanım sonunda serbest bırakılır. Tanım bir Mi karakter, blok bir MiB ve SQL satırı 2000 UTF-8 bayt sınırındadır. Yetki yoksa veya tanım görünmüyorsa işlem engellenir.

Önce test SqlObjectGuard sınıfı eksik olduğu için derlenmedi. İlk uygulama sonrası iki Main birim ve iki gerçek Oracle testi 01:32 koşumunda geçti. Tablo kolon varsayılanı, trigger gövdesi ve indeks kolonları değiştirildiğinde aynı ad altındaki tanım reddedildi. Kanıt .local/sql-object-guard-red.log ve .local/sql-object-guard-green.log dosyalarıdır.

Ek durum koşumunda iki Main birim ve üç Oracle testi 01:33 tarihinde geçti. Trigger disable ve indeks unusable durumları yakalandı. Oturumun PRETTY transform ayarı değiştirilse de ayrı handle üzerinde alınan tanım kararlı kaldı. Kanıt .local/sql-object-guard-state.log dosyasıdır. Uzun Unicode trigger metni ve iki gerçek istemci kontrolleri tam native regresyona eklendi. Bu koşumun sonucu ayrıca kaydedilecek.

Tek nesne kontrolü yeni eklenen indeks veya trigger envanterini doğrulamaz. VPD, profil dışı FK listesi, sequence ve kalıcı sabit eşleme ayrıca bağlanacaktır. Bileşen henüz render-sql komutu olarak sunulmadı. Kapsam, güvenlik ve kalan bütünleştirme gereksinimleri operations/sql-guards.md dosyasında açıklandı.

Uzun Unicode trigger testi ilk tam native regresyonda ORA-22831 üretti. Bu koşum başarılı kabul edilmedi. Sabit 500 UCS2 konum adımı, Oracle'ın surrogate sınırında daha kısa döndürdüğü parça sonrasında emoji ortasından yeni okuma başlatabiliyordu. Okuma konumu DBMS_LOB.SUBSTR sonucunun LENGTH2 değeri kadar ilerleyecek şekilde düzeltildi. Her parçanın özgün konumu ve gerçek uzunluğu saklanır. SQL bloğu bu uzunluğu da özetle birlikte yeniden denetler.

2026-11-16 01:42 ayrı çıktı klasöründeki hedefli koşum iki Main birim ve altı canlı testle geçti. Uzun emoji ve Türkçe trigger metni, varsayılan değişimi, trigger disable, indeks unusable ve iki gerçek SQL istemcisi kontrolleri bu koşumdadır. Kanıt .local/sql-object-guard-unicode-green.log dosyasıdır. Önceki başarısız tam koşumun kaydı .local/sql-object-guard-native-regression.log olarak korunur. Son düzeltmeyle tam regresyon ayrıca yapılmalıdır.

İlk tam native koşum 01:43 tarihinde 233 birim ve 85 canlı senaryoyla sonlandı. Birim testleri ve 84 canlı senaryo geçti. Uzun Unicode nesne tanımı testi ORA-22831 nedeniyle hata verdi. Başka hata veya atlama yoktu. Düzeltilmiş kaynakla tam koşum .local/sql-object-guard-native-fixed-regression.log dosyasına yeniden başlatıldı. Sonuç henüz kesinleşmedi.

## 2026-11-16 tablo envanteri ve NLS kapsamı

SqlTableInventory hedef tablonun ALL_TABLES kaydını, indeks, trigger, constraint, VPD ve gelen FK envanterini saklar. SQL bloğu her bölümün satır sayısını ve her özgün satırın bütün alanlarını tekrar karşılaştırır. Eklenen, kaldırılan veya durum değiştiren satır ODT_INVENTORY_CHANGED hatası verir. Gelen birleşik FK'nin child ve parent kolonları POSITION üzerinden birlikte doğrulanır. Çağıranın tam veya kısmi referans görünürlüğü aynen korunur. Tam görünürlükte DBA erişimi kaybolursa ALL görünümlerine sessiz geçiş yapılmaz.

İlk test sınıfı yokken derleme başarısız oldu. Envanter eklendikten sonra 01:47 koşumunda iki Main birim ve iki Oracle testi geçti. Yeni unique indeks, trigger, trigger disable, profil dışındaki yeni FK ve aynı ad altındaki FK kolon sırası değişimi reddedildi. Kanıt .local/sql-table-inventory-red.log ve .local/sql-table-inventory-green.log dosyalarıdır.

Ek NLS testi büyük-küçük harfi farklı iki tırnaklı tablo için hata buldu. Dilsel ve BINARY_CI oturumunda kapsamın açık binary eşitliği yoktu. Bu test önce .local/sql-table-inventory-nls-red.log ile başarısız oldu. Tablo filtreleri ve FK sözlük join alanları açık COLLATE BINARY kullanacak şekilde düzeltildi. Sonraki üç Oracle testi geçti. Kanıt .local/sql-table-inventory-nls-green.log dosyasıdır.

2026-11-16 01:52 koşumunda 233 birim ve 15 gerçek Oracle ile native istemci testi geçti. İki ayrı SQLPlus ve SQLcl testinde NLS ayarına rağmen başka tırnaklı tablonun indeksi seçilen envantere girmedi. Seçilen tabloya eklenen yeni trigger reddedildi. Önceki satır ve Unicode nesne tanımı testleri de aynı kaynakta geçti. Kanıt .local/sql-guards-inventory-regression.log dosyasıdır. İzole çıktı klasörü target/inventory-acceptance-d9a59654-5881-4f8c-93a9-96e39d13aeb6 oldu. Çalışma kaydı .local/inventory-acceptance-build.txt dosyasında tutulur.

Sözlük alanı, kayıt sayısı ve üretilen blok sınırları operations/sql-guards.md içinde açıklandı. Test ortamında VPD listesi boştur. Politika ekleme veya değiştirme kabulü yapılmış sayılmadı. Envanter ve nesne gövdesi kontrolü birlikte kullanılmalıdır. Sequence, sabit ID eşleme ve render-sql komut bütünleştirmesi devam eder.

Önceki Unicode düzeltmesinin geniş native koşumunda SQLcl karma eşleme senaryosu ROLLBACK_UNKNOWN ve ROLLBACK_UNCONFIRMED verdi. Bu koşum başarılı kabul edilmedi. Yeni kontrol sınıfları henüz bu aktarım yoluna bağlı değildir. Bu bilgi tek başına hatanın nedenini kanıtlamaz. Başarısız senaryo adı SqlClientMappingIT.runnerCommitsMixedCompositePlanAndRecoversAllMappings ve koşum kaydı .local/sql-object-guard-native-fixed-regression.log dosyasıdır. Mevcut koşum tamamlandıktan sonra senaryo tek başına ayrıca incelenecektir.

Tam native koşum 01:54 tarihinde tamamlandı. 233 birim testi geçti. 85 canlı senaryonun 82'si geçti, üçü başarısız oldu. Hatalar SqlClientIT.commitsOnlyAfterFixedMappingsAndReadyAreDurable, SqlClientIT.nativeFailuresNeverCommitOrAutomaticallyRetry ve SqlClientMappingIT.runnerCommitsMixedCompositePlanAndRecoversAllMappings senaryolarındadır. Üçünde de ROLLBACK_UNCONFIRMED görüldü. Bu tam koşum başarılı kabul edilmedi. Diğer canlı koşumlar tamamlandıktan sonra yalnız SqlClientMappingIT sınıfı tek fork ile .local/sql-client-mapping-isolated.log kaydına başlatıldı. Yeni ID veya iş verisi için ürün otomatik tekrar politikası değiştirilmedi.

## 2026-11-16 native hata incelemesi

Geniş koşumdaki SQLcl eşleme hatasını daraltmak için yalnız SqlClientMappingIT tek fork ile çalıştırıldı. Dört canlı test 2026-11-16 01:56 tarihinde geçti. Kanıt .local/sql-client-mapping-isolated.log dosyasıdır. Bu sonuç önceki ROLLBACK_UNCONFIRMED hatasının kök nedenini açıklamaz veya başarısız geniş koşumu geçerli hale getirmez.

Testlere SqlClientTrace yardımcı sınıfı eklendi. Gerçek SqlClientConnection.Factory ve kanal çağrıları aynen korunur. Yardımcı yalnız ilk IOException için OPEN, EXCHANGE veya READ adım numarasını ve izinli kısa hata kategorisini tutar. ORA, SP2 ve PLS numaraları, yanıt zaman aşımı, işaret öncesi EOF, giriş IO ve değer protokolü ayrı sınıflanabilir. Ham SQL, satır değeri, parola, istemci çıktısı veya ham exception mesajı saklanmaz. Ürün kaynağı ve hata davranışı değiştirilmedi. Eski testlerin ilk yazım tarihi korundu.

Aynı anda başka Oracle testi çalıştırılmadan SqlClientIT normal commit ve native hata enjeksiyonu senaryoları ile SqlClientMappingIT yeniden başlatıldı. İlk 12 canlı senaryo geçti. Karma eşleme sınıfının sonucu devam eden .local/sql-client-failure-trace.log kaydından alınacaktır. Bu koşum tam native regresyon veya fiziksel ağ kesintisi kabulü değildir.

02:01 tarihli izlemeli koşum iki Main birim ve 16 gerçek istemci testiyle geçti. SqlClientIT normal commit ve hata enjeksiyonu seçimi 12 senaryo, SqlClientMappingIT dört senaryo içerdi. Kanıt .local/sql-client-failure-trace.log dosyasıdır. Koşum tek fork ile ve başka Oracle testleri eşzamanlı çalıştırılmadan yapıldı. Önceki üç ROLLBACK_UNCONFIRMED hatası bu kez tekrarlanmadı. Nedeni kesinleşmediği için giderilmiş ilan edilmedi. Son tam native kabulü ayrıca güncel kaynaklarla yapılmalıdır.

## 2026-11-16 onaylı plan için birleşik SQL şema kontrolü

SqlSchemaGuard onaylı ExecutionPlan için hedef kimliği, tablo envanterleri, bilinen tablo, indeks ve trigger tanımları ile sequence ayarlarını birleştirir. Yakalama öncesinde ve sonrasında canlı metadata, SqlClientCapabilities ve gelen referans kataloğu planla karşılaştırılır. Yeni hedef tanımı otomatik onay sayılmaz. Kontrol blokları Writer üzerinden ayrı ayrı yazılır. Bütün betik tek String içine alınmaz. Başka owner tablolarının görünür yetki kümesi ayrıca karşılaştırılır. Kalıcı ID eşlemesi ve iş verisi bu bileşen tarafından yazılmaz.

SqlSequenceGuard sequence'in min, max, increment, cache, cycle, order, scale, shard ve session ayarlarını karşılaştırır. LAST_NUMBER kullanılmaz. NEXTVAL ve CURRVAL çağrılmaz. Mevcut sequence ilerlemesi kabul edilir, ayar değişimi ODT_SEQUENCE_CHANGED hatası verir.

İlk test sınıf eksikliği nedeniyle derlenmedi. İlk uygulamadan sonra iki Main birim ve üç doğrudan Oracle kontrolü geçti. Değişmiş hedefe yeniden yakalama engellendi. Yeni trigger, profil dışından gelen FK ve sequence increment değişimi reddedildi. Sequence NEXTVAL ilerlemesi kabul edildi. Kanıt .local/sql-schema-guard-red.log ve .local/sql-schema-guard-green.log dosyalarıdır.

Sonraki koşumda 233 birim testi ve altı canlı senaryo çalıştı. İki gerçek native istemci senaryosu başarısız oldu. SERIALIZABLE transaction başlatıldıktan sonra normal sözlük sorgusu eski sequence ayarını gördü. Sonradan yapılan INCREMENT BY değişimi yakalanmadı. Bu koşum başarılı kabul edilmedi. Kanıt .local/sql-schema-guard-native-regression.log dosyasıdır.

Metadata blokları bağımsız anonim autonomous transaction içinde çalışacak şekilde düzeltildi. Yalnız sözlük ve metadata okunur. Başarılı veya hatalı bitişte sadece metadata transaction'ına rollback gönderilir. İş transaction'ına commit veya rollback gönderilmez. Kalıcı procedure veya tablo oluşturulmaz. Oracle autonomous transaction belgesi operations/sql-guards.md içinde kaynak olarak verildi.

02:17 tarihli hedefli koşumda iki Main birim ve altı canlı senaryo geçti. SQLPlus ve SQLcl artık SERIALIZABLE ana transaction açıkken güncel sequence ayar değişimini yakaladı. Görünür başka owner yetki kontrolü SYS.DUAL için salt okunur denendi. Beklenen kümeye olmayan bir yetki eklenince reddedildi. Bu test başka owner tablosuna veri aktarma veya CREATE yetkisiz hesap kabulü değildir. Kanıt .local/sql-schema-guard-current-metadata.log dosyasıdır.

Ardından ana transaction'ın bekleyen kaydını ve eski veri görüntüsünü koruduğunu kanıtlayan native assertion'lar eklendi. Metadata kontrolü sonrasında ana transaction içinde bekleyen kayıt görünür olmalı, dış JDBC bağlantısında görünmemeli ve kaynakta sonradan commit edilmiş değişiklik ana SERIALIZABLE görüntüyü değiştirmemelidir. Bu güçlendirilmiş koşum .local/sql-schema-guard-transaction-regression.log dosyasına başlatıldı. Sonucu ayrıca kaydedilecektir.

02:20 tarihli güçlendirilmiş koşumda 233 birim testi ve altı canlı senaryo geçti. İki gerçek istemcide metadata kontrolü bekleyen iş kaydını ne commit ne rollback etti. Ana SERIALIZABLE transaction eski kaynak görüntüsünü okumaya devam etti. Aynı anda güncel sequence ayarı kontrolü değişikliği reddetti. Kanıt .local/sql-schema-guard-transaction-regression.log dosyasıdır. Bu sonuç bağımsız render-sql komutunun veya önceki başarısız geniş native koşumun tamamlandığı anlamına gelmez.

## 2026-11-16 bağımsız SQL son görüntü ve özel dosya üretimi

SqlPostimageGuard gerçek satırı Oracle oturumunda özetleyip geçici CLOB bind içinde tutar. NULL ve kolon sınırları ayrı etiketlidir. Metin 128 Unicode karakter, RAW 512 bayt parçalarla SHA-256 zincirine alınır. Kolon adı, sıra ve tipler başlangıç özetine bağlıdır. Açık satır veya özet istemci çıktısına basılmaz. Sonraki trigger'ın önceki audit alanını değiştirmesi de son kontrolde reddedilir. Geçici CLOB kalıcı hedef kurulumu veya iş LOB desteği sayılmaz.

Sınıf eksikliği RED kanıtı .local/sql-postimage-guard-red.log dosyasıdır. İlk uygulama gerçek istemcilerde NLS_CALENDAR değişiminde başarısız oldu. Alanı daraltan .local/sql-postimage-guard-nls-diagnostic.log ve salt sentetik tarih incelemesi .local/sql-postimage-date-probe.log, saat dilimli timestamp gösteriminin takvimden etkilendiğini gösterdi. TO_CHAR içinde açık Gregorian parametresi kullanıldı. Testin nanosaniye değişimi ayrıca SECOND(1,9) ile düzeltildi. Varsayılan interval hassasiyeti değişimi sıfıra yuvarlıyordu. Test kontrolü gevşetilmedi.

02:38 koşumunda iki Main birim ve iki gerçek native son görüntü testi geçti. Sayı, uzun Unicode, CHAR, uzun RAW, NULL yönü, DATE, TIMESTAMP nanosaniyesi ve saat dilimi kimliği farkları reddedildi. NLS ayar değişimleri aynı kayıt için kabul edildi. Sonraki gerçek trigger eski audit alanını değiştirdiğinde hata verildi ve kapanan istemcinin rollback sonucu bağımsız JDBC ile doğrulandı. Geçici alan bırakma da iki istemcide çalıştı. Kanıt .local/sql-postimage-guard-precision-green.log dosyasıdır.

StandaloneSqlRenderer mevcut sabit ScriptArtifact ile aynı plana bağlı SqlSchemaGuard alır. Hedef, envanter, tanım ve sequence kontrollerini, ön görüntü kilitlerini, mapped unique denetimlerini, aynı iş DML'ini ve son görüntü saklama kontrollerini akışa yazar. Commit göndermez. Açık SQL dosyasının CLI ve kalıcı günlük bağlantısı henüz tamamlanmadı. İlk dört canlı testte iki normal audit aktarımı geçti. Değişmiş ön görüntü senaryoları IOException ile durdu ancak beklenen güvenli hata numarası assertion'ı geçmedi. Kanıt .local/sql-standalone-renderer-green.log dosyasıdır. Bu koşum tam başarılı sayılmadı ve hata kaynağı ayrıca incelenmektedir.

SqlOutputFile yalnız özel OperatorWorkspace çalışma klasöründe transfer.sql üretir. UTF-8 bayt sınırı yazım öncesinde uygulanır. Tam dosya diske zorlandıktan sonra hard link ile yayımlanır. Mevcut veya eşzamanlı oluşturulmuş hedef değiştirilmez. Üretici hatası, sınır aşımı veya klasör işaret değişiminde yayın yapılmaz. Kısmi dosya temizlenir. Bu bileşen veritabanına bağlanmaz ve günlük durumunu değiştirmez.

02:44 koşumunda dört gerçek dosya testi geçti. Özel ACL veya POSIX izinleri, Unicode bayt sınırı, bağımsız SHA-256 karşılaştırması, normal ve yarışan hedefi koruma, hata ve klasör değişimi kontrol edildi. RED ve GREEN kanıtları .local/sql-output-file-red.log ve .local/sql-output-file-green.log dosyalarıdır. Tüm birim ve geniş native regresyon bu bileşenler sonrasında ayrıca yapılacaktır.

02:46 dar incelemede değişmiş ön görüntü testinin iki istemcide de INPUT_IO mesajı aldığı doğrulandı. Betik erken EXIT ile kapanırken bütün dosyayı pipe'a yazan test kanalı önce yazım hatası görebiliyordu. Ürün hata veya tekrar politikası değiştirilmedi. Negatif test aynı üretilmiş SQL bloklarını sırayla çalıştırıp gerçek Oracle hata numarasını kontrol edecek biçime alındı. Normal audit senaryosu bütün betiği tek parça çalıştırmaya devam etti. 02:48 koşumunda dört dosya birim testi ve dört native betik testi geçti. Gerçek ORA-20985 reddi ve sonradan commit edilmemiş audit sonucu doğrulandı. Kanıt .local/sql-standalone-renderer-preimage-diagnostic.log ve .local/sql-standalone-renderer-block-green.log dosyalarıdır.

render-sql Main ve TransferCommands içine bağlandı. Tam planHash ve --allow-plaintext true zorunludur. Kalıcı yerel claim alınmadan ID tahsis edilmez. Her tahsis ve bütün sabit FK eşlemeleri dosya yayımlanmadan önce şifreli günlüğe yazılır. İş DML'i bu komutta çalışmaz. Sonuç MANUAL_PENDING ve commitConfirmed false olur. Gerçek elle yürütme gözlenmediği için BeforeImage, RowResult, READY_TO_COMMIT veya terminal başarı olayı üretilmez. Günlük APPLYING olarak korunur. Aynı planın apply veya yeniden render girişimi engellenir.

Gerçek CLI testi önce komut eksikliği nedeniyle iki senaryoda başarısız oldu. Kanıt .local/sql-render-command-red.log dosyasıdır. 02:52 koşumunda altı birim ve iki native CLI testi geçti. Her istemci için üç parent ve üç child paketlendi. INSERT_NEW, UPDATE ve SKIP_REUSE kararları şifreli plana çevrildi. Altı tahsis ve altı sabit eşleme, açık dosya çalıştırılmadan bağımsız günlük okuyucusuyla doğrulandı. Dosya, gerçek native oturuma UTF-8 içerik olarak verildi. Bu test istemcinin @ dosya komutunu veya son taşınabilir dağıtımı ayrıca doğrulamaz.

Native betik sonrasında bağımsız JDBC bağlantısı eski hedefi gördü. Test aynı oturumda açık COMMIT gönderince yeni parent 100 ve child FK değerleri, güncellenen hedef 90, korunan yeniden kullanım hedefi 91 ve eski child 91/77 doğrulandı. Dosya üretimi veya tekrar denemesi ek sequence değeri tüketmedi. Elle commit sonrasında günlük başarıya dönüştürülmedi. report kodu 4, reconcile AMBIGUOUS ve cleanup reddi doğrulandı. Kanıt .local/sql-render-command-green.log dosyasıdır.

Bu dar koşum başladıktan sonra kaynakta tam plan dosyasını her ID tahsisinde yeniden hash'leyen gereksiz döngü kaldırıldı. Plan bütünlüğü döngü öncesinde ve dosya yayını öncesinde doğrulanır. Referans dönüştürücü de kayıtlar arasında yeniden kullanılır. Bu son kaynakla bütün birim testleri ve tam native regresyon .local/operator-render-sql-native-regression.log dosyasına başlatıldı. Önceki geniş native koşumdaki ROLLBACK_UNCONFIRMED hataları giderilmiş ilan edilmedi. Sonuç ayrıca kaydedilecektir.

## 2026-11-16 bağımsız SQL ara kod incelemesi

requesting-code-review skill'iyle ayrı ve geçmiş oturumu taşımayan bir inceleme bağlamı açıldı. İnceleme yalnız mevcut çalışma ağacını okudu. Dosya, Git, Maven, native istemci veya Oracle üzerinde değişiklik ve test çalıştırmadı. Kapsam bağımsız SQL şema ve görüntü kontrolleri, özel dosya yayını, sabit ID günlüğü ve operatör bağlantısıydı. Bu ara inceleme bütün ürünün şifreleme ve karar motoru son incelemesinin yerine geçmez.

İnceleme, CHECK constraint değişiminin plan onayı ile render-sql yakalaması arasındaki boşlukta kabul edilebildiğini buldu. OracleMetadataReader anahtar ve ilişki listesine yalnız P, U ve R constraint türlerini alıyordu. C koşulları onaylı TableMetadata hash'ine girmediğinden yeni envanter ve DDL kontrolleri yakalama anındaki değişmiş CHECK tanımını başlangıç sayabiliyordu. Yakalama sonrasındaki kontrol bu onay boşluğunu kapatmaz. Bulgu doğrulandı ve önemli düzeltme olarak açık tutuldu.

SqlClientCapabilitiesIT içine CHECK ekleme, silme, devre dışı bırakma ve aynı isimle koşul değiştirme senaryoları eklendi. Mevcut geniş native koşum bu testler yazılmadan derlenmiştir. Dört yeni senaryo o koşumun sonucu sayılmaz. Önce eski üretim koduyla başarısızlık gözlenecek, sonra tam CHECK koşulu ve durumunu onaylı metadata özetine bağlayan düzeltme yapılacaktır. Bu satır yazılırken düzeltme uygulanmadı.

03:13 tarihinde geniş koşum bitti. 237 birim testi geçti. 104 canlı senaryodan 103'ü geçti, biri hata aldı. SqlClientIT.commitsOnlyAfterFixedMappingsAndReadyAreDurable SQLPlus hazırlığında OracleMetadataReader.constraintColumns sorgusu ORA-18730 ve socket read timed out ile kesildi. Hata KeyAllocator oluşturulurken, native yürütücü başlamadan önce oluştu. Bu koşum başarılı kabul edilmedi. Önceki ROLLBACK_UNCONFIRMED sonucu bu koşumda görülmediği için giderildi denmedi. Kanıt .local/operator-render-sql-native-regression.log dosyasıdır. Yeni CHECK regresyonları bu koşumda bulunmaz.

Dört onay boşluğu testi eski kodda beklenen PlanValidationException oluşmadığı için başarısız oldu. Kanıt .local/sql-check-approval-red.log dosyasıdır. OracleMetadataIT içinde 4.000 karakterden uzun bir CHECK koşulunun yalnız sonundaki first metni other ile değiştirildi. Aynı isim ve durum korunmasına rağmen eski metadata hash'i değişmedi. Bu ayrı RED kanıtı .local/sql-check-long-condition-red.log dosyasıdır. PreviewCodecTest yeni hash alanı ve kurucu eksikliğiyle .local/sql-check-codec-red.log içinde ayrıca derleme hatası verdi.

TableMetadata içine checkConstraintsHash eklendi. Eski bellek kurucusu korunur ancak bu kurucu CHECK kanıtı üretmez. Canlı okuyucu boş küme dahil her zaman dolu özet verir. OracleMetadataReader C kurallarının tam LONG koşulunu, adını, durumlarını, RELY, INVALID, BAD, GENERATED ve VIEW_RELATED alanlarını sürümlü ve uzunluk çerçeveli SHA-256 ile bağlar. NULL ve boş alanlar ayrıdır. Sayı ve tablo kimliği de özete girer. Sorgu kapsamı ve ad sırası açık BINARY kullanır. LONG son kolondur ve aynı kaydın skalerlerinden sonra tüketilir. Metin veya görünürlük eksikse sessizce devam edilmez.

03:19 koşumunda on codec birim ve beş gerçek Oracle testi geçti. Dört onay boşluğu reddedildi. Uzun CHECK koşulunun sonundaki değişiklik hash'i değiştirdi. Preview codec dolu CHECK hash'ini korudu, eksik veya değiştirilmiş bağı reddetti. Kanıt .local/sql-check-approval-green.log dosyasıdır. Kaynak manifest testine eksik ve biçimi bozuk CHECK alanı reddi de eklendi. Bu son iki durum hedefli koşum derlendikten sonra eklendiğinden sonucu geniş regresyondan alınacaktır.

Yeni metadata alanı eski geliştirme paketleri için otomatik onay değildir. Eksik alanlı paket, önizleme ve planlar yeniden oluşturulmalıdır. Bu değişiklik ve keşif sınırları operations/sql-guards.md içinde açıklandı. Son kaynaklarla bütün birim testleri ve Oracle regresyonu .local/operator-check-binding-oracle-regression.log dosyasına başlatıldı. Native ve son taşınabilir artifact kabulü bu koşumun yerine geçmez.

Aynı bağımsız inceleme bağlamı düzeltme kodunu salt okunur tekrar değerlendirdi. CHECK bulgusunun kapandığını, çerçeveleme, alan kapsamı, LONG okuma ve onay bağı için yeni bir hata görmediğini bildirdi. Mevcut hedefli koşum kaydındaki on birim ve beş Oracle sonucu ayrıca kontrol edildi. İncelemeci yeni test veya Oracle işlemi başlatmadı. Bu sonuç geniş regresyonun veya bütün ürün güvenlik kabulünün tamamlandığı anlamına gelmez.

Şifreleme ve karar motoru için ayrı ve konuşma geçmişi aktarılmayan crypto_decision_review incelemesi de tamamlandı. Archive, codec, decision, ilgili conflict kodu ve tüketici sınırlarında doğrulanmış Critical, Important veya Minor bulgu bildirilmedi. JOSE izin listeleri, imzalı manifest, bütün parça doğrulaması, açma sınırları, kayıt kimliği, açık kararlar, iş eşleşmesi, FK dönüşümü, kalıcı günlük ve belirsiz commit kuralları incelendi. Test çalıştırılmadı. Kaynak kimliği, kapsam ve dışarıda kalan kabul koşulları reviews/2026-11-16-independent-review.md içinde kaydedildi.

03:34 tarihli Oracle regresyonunda 238 birim testi geçti. 208 canlı test sonucunun 207'si geçti, biri hata aldı. GeneratedKeyIT BeforeAll hazırlığında SelectionPlanner metadata keşfi sırasında yeni CHECK sözlük sorgusu ORA-18730 ve socket read timed out verdi. Sınıfın kendi test metotlarına ulaşılamadı. Bu koşum başarılı kabul edilmedi. Kanıt .local/operator-check-binding-oracle-regression.log dosyasıdır. Zaman aşımı için otomatik tekrar veya süre artışı yapılmadı. Yeni source hash ve diğer geçen senaryolar tek başına tam kabul yerine sayılmadı.

Gerçek @ dosya komutu kabulü için SqlClientRenderOperatorIT boşluk ve Türkçe karakter içeren workspace yoluna alındı. İlk süreçte açık ROLLBACK ile eski hedefin korunması, yeni süreçte aynı sabit dosyadan açık COMMIT ile doğru son hedef beklenir. NativeSqlFileSession test yardımcısı ayrı ve özel çalışma klasöründen SQLPlus veya SQLcl -R 1 başlatır. Parola yalnız stdin kanalındadır. Geçmiş ve güncellemeler kapalıdır. Dosya yolu tırnaklanır. İstemci hata çıktısı mevcut kapalı hata okuyucusuyla denetlenir. Ürün kaynağı değişmedi.

Oracle regresyonu paylaşılan hedefte sürerken test kaynaklarının RED derlemesi ayrı .local klasörüne yalnız javac ile yapıldı. Eksik runFileCommand metodu iki hata verdi. Yardımcı uygulandıktan sonra yine ayrı klasöre iki test kaynağı derlendi. Maven, Oracle veya native istemci bu derleme kontrollerinde çalıştırılmadı. Kanıt .local/sql-at-file-acceptance-red.log ve .local/sql-at-file-compile-green.log dosyalarıdır. Oracle koşumu kapandıktan sonra gerçek @ kabulü .local/sql-at-file-acceptance-green.log dosyasına başlatıldı. Sonucu ayrıca kaydedilecektir.

03:37 koşumunda iki gerçek dosya senaryosunun SQLcl kısmı geçti. SQLPlus, @ tam dosya çağrısında hazır işaretinden önce kapandı. .local/sql-at-file-acceptance-green.log başarılı koşum sayılmadı. Ek test tanısı FILE aşamasında EXIT_1 bildirdi. Kanıt .local/sql-at-file-sqlplus-diagnostic.log dosyasıdır. Ham istemci çıktısı veya parola kaydedilmedi.

SqlClientFileCommandIT farklı yol türlerinde yalnız ayırt edilebilir Oracle hatası veren küçük bir anonim blok açtı. İş DML'i veya DDL çalışmadı. SQLPlus ASCII ve boşluk içeren tam yolları açtı. Türkçe tam yolda aynı dosyayı açmadan kapandı. SQLcl üç yolu da açtı. Kanıt .local/sql-at-file-path-diagnostic.log dosyasıdır. Bu ayrım gerçek dosya adı ve istemci davranışını içerik veya ürün DML'inden ayırdı.

Yardımcı süreç dosyanın kendi klasöründen başlatılıp yalnız göreli dosya adı @ komutuna verildi. Dosya kopyalanmadı ve otomatik tekrar eklenmedi. 03:48 koşumunda iki Main birim ve dört canlı dosya testi geçti. Hem SQLPlus hem SQLcl Türkçe ve boşluk içeren klasörde gerçek transfer.sql açtı. İlk oturumda açık ROLLBACK sonrasında eski hedef korundu. İkinci yeni oturumda açık COMMIT ile sabit ID, güncelleme, yeniden kullanım ve çocuk FK değerleri doğrulandı. Üç farklı yol türünün küçük blok kontrolü de iki istemcide geçti. Kanıt .local/sql-at-file-relative-green.log dosyasıdır. Göreli çağrı ve SQLPlus NLS_LANG koşulu işletim rehberine işlendi.

03:58 kontrolünde bütün 238 birim testi ve beş GeneratedKeyIT senaryosu geçti. Geniş koşumda hazırlık zaman aşımı alan sınıf bu kez gerçek identity, trigger ve LOB locator yollarına ulaştı. Kanıt .local/operator-check-generated-key-control.log dosyasıdır. Bu izole sonuç önceki başarısız geniş koşumu geçerli hale getirmez ve zaman aşımının kök nedenini açıklamaz.

Yeni geliştirme paketi öncesinde gerçek eski artifact üzerinde operatör rehberlerinin yerel bağlantıları sınandı. Test compatibility.md dosyasından ../implementation-progress.md bağlantısının paket içinde bulunmadığını gösterdi. Kanıt .local/portable-doc-links-red.log dosyasıdır. Paketleme yalnız docs/operations kopyalıyordu. Build-Portable proje docs klasörünü bütünüyle kopyalayacak biçime alındı. Eski artifact değiştirilmedi. Yeni pakette tasarım, ilerleme ve inceleme kayıtlarının da aynı bağlantı düzeninde bulunması beklenir. Paketleme girdilerindeki bütün docs, examples ve distribution dosyaları korunan kimlik bilgileri açısından tarandı, eşleşme bulunmadı.

04:05 tarihinde dördüncü geliştirme paketi ayrı Maven derleme klasöründen üretildi. 238 birim testi geçti. 450 teslim dosyası, Temurin 21.0.13+9-LTS runtime, on bir runtime bağımlılığı ve SBOM içerir. ZIP özeti 0f25bf73d91df9739cf6b0f3fef193d5fdfb2e20f436fb9d95ff96a52afc855e oldu. manifest sourceTreeSha256 değeri 9b18f95de3c418abda778e561f2c8905c09de613f6f3f441055c23a677dcf330, Git HEAD 43bb8cf4cf58507784c4c978140d872a5ec19409 ve dirty true olarak kaydedildi. releaseCandidate false kaldı. Kanıt .local/portable-build-4.log dosyasıdır.

ZIP özeti yeniden karşılaştırılıp arşiv yollarının hedef içinde kaldığı denetlendi. Paket target/portable acceptance 4 adlı boşluk içeren yeni klasöre açıldı. 04:19 tarihli ayrı süreç kabulünde iki Main birim ve on beş canlı senaryo geçti. Altı OperatorWorkflow, dört PortableDistribution, iki SqlClientOperator, iki SqlClientRenderOperator ve bir TriggerApproval senaryosu çalıştı. Dosyalar ve SBOM bileşenleri bağımsız özetlendi, lisanslar korundu ve yerel belge bağlantıları paket içinde bulundu. Kanıt .local/portable-4-operator-acceptance.log dosyasıdır.

Ürün komutları PATH ve JAVA_HOME geçersiz ayarlanmış alt süreçlerde yalnız paket runtime'ıyla çalıştı. Gerçek @ dosya test yardımcısı da bu koşumda native istemcinin JAVA_HOME değerini paket runtime'ına aldı ve PATH'i geçersiz tuttu. SQLPlus ile SQLcl hem gözetimli apply hem ayrı dosya yolu senaryolarında geçti. Açık dosya kendi Türkçe ve boşluk içeren klasöründen göreli çağrıldı. İşlem sonuçları, kalıcı ID/FK eşlemeleri, açık commit/rollback ve elle günlüğün belirsiz kalması korundu. Bu sonuç düşük yetkili hesap, TCPS, hacim veya fiziksel süreç kesintisi kabulü yerine geçmez.

## 2026-11-16 güncel tam native regresyon

04:47 tarihinde CHECK onay bağlaması ve gerçek @ dosya testlerini içeren tam native koşum bitti. Komut ./mvnw.cmd -B -Psqlclient-it -DforkCount=1 verify oldu. 238 birim ve 110 canlı test geçti. Hata veya atlama yoktur. Toplam süre 21 dakika 44 saniyedir. Kanıt .local/operator-check-binding-native-regression.log dosyasıdır.

Bu koşum iki native operatör apply ve iki render-sql akışını, bütün SQL kontrol bileşenlerini, uzun CHECK koşulu onayını ve iki istemcinin gerçek dosya açmasını birlikte çalıştırdı. Önceki başarısız koşum kayıtları korunur. Yeni başarılı koşum eski zaman aşımı veya ROLLBACK_UNCONFIRMED sonuçlarının kök nedenini açıklamaz. Güncel tam JDBC Oracle regresyonu ve son dağıtım bütün kabul koşullarıyla ayrıca doğrulanmalıdır.

## 2026-11-16 fiziksel süreç kesintisi ve günlük kaybı

PortableProcessCutIT önce yazıldı. Yardımcı tip eksikliği izole javac derlemesinde doğrulandı. Ardından yalnız test kaynaklarına ProcessCommitCut ve OperatorTestEnvironment.startInstrumented eklendi. Windows paylaşımlı bellek JDI bağlantısı rastgele yerel isimle açılır. TCP portu açılmaz, yerel değişkenler okunmaz ve ürün kaynakları değiştirilmez. Gerçek paket runtime'ı devralınan Java seçenekleri temizlenip PATH ve JAVA_HOME geçersiz ayarlanarak başlatılır.

İlk gerçek koşum iki senaryoda ürün başlamadan InvalidPathException verdi. Windows Path çözümlemesi lib/* değerindeki yıldızı reddetti. Test yardımcısında yalnız lib klasörü Path ile çözülüp classpath yıldızı metin olarak eklendi. Kanıt .local/portable-physical-process-cut.log dosyasıdır. Bu hata ürün veya Oracle kesinti sonucu sayılmadı.

04:50 tekrar koşumunda iki Main birim ve iki fiziksel kesinti senaryosu geçti. Komut -Pportable-it -DforkCount=1 -Dtest=MainTest -Dit.test=PortableProcessCutIT ile dördüncü ZIP'ten açılan dağıtımı kullandı. Toplam süre 1 dakika 38 saniyedir. Kanıt .local/portable-physical-process-cut-classpath.log dosyasıdır.

Test, oracle.jdbc.driver.PhysicalConnection.commit() girişini ApplyEngine.apply çağrı yığınında yakaladı. İlk senaryoda commit gövdesi başlamadan kendi sürecini zorla kapattı. İkinci senaryoda normal MethodExitEvent noktasında bütün Java thread'leri askıdayken kapattı. Böylece istisna dönüşü başarı sayılmadı ve terminal günlük yazımına geçilmedi. Bu yöntem fiziksel ağ veya elektrik kesintisi kabulü değildir.

Her iki durumda şifreli günlük READY_TO_COMMIT durumunda kaldı ve COMMIT_UNKNOWN olarak yorumlandı. İki tahsis, iki gerçek ID/FK eşlemesi ve iki son görüntü bağımsız okuyucuyla doğrulandı. Bağımsız hedef okuması ilk durumda yalnız eski parent ve child kontrol kayıtlarını, ikinci durumda eklenen parent 100 ve child 100/1 kaydını da buldu. Reconcile OBSERVED_BEFORE veya OBSERVED_AFTER verdi. commitProvenByObservation false kaldı. Gerçek bağlantı sırlarıyla tekrar apply engellendi. Temizlik reddedildi ve günlük değişmedi.

Test yalnız kendi günlüğünü özel yedeğe kopyalayıp sildi. Eksik günlük raporu reddedildi. Claim korunduğu için ikinci apply ve cleanup yine reddedildi. Hedef ve yedek kanıt değişmedi, anahtar deposu korundu. Son sequence NEXTVAL 101 oldu. Böylece engellenen denemelerin yeni tahsis tüketmediği doğrulandı. Bu sonuç bütün workspace ve claim birlikte kaybolduğunda tek uygulama güvencesi vermez.

Yeni testler ürün JAR'larını değiştirmedi. Dördüncü geliştirme artifact'ı son kaynak kimliğini içermez. Final paket, güncel testler ve belgelerle yeniden üretilip kabul edilmelidir. CREATE yetkisiz hesap ve gerçek TCPS için DBA hazırlığı, 100.000 kayıt ve 64 MiB LOB uygulama hataları açık kalır.

## 2026-11-16 güncel tam JDBC Oracle regresyonu

05:05 koşumunda ./mvnw.cmd -B -Poracle-it -DforkCount=1 verify tamamlandı. 238 birim ve 212 canlı Oracle testi geçti. Hata veya atlama yoktur. Süre 14 dakika 28 saniyedir. Kanıt .local/operator-physical-cut-oracle-regression.log dosyasıdır. Fiziksel kesinti ve sipariş paket testleri Portable adıyla ayrı profile aittir, bu toplamda bulunmaz.

Önceki geniş Oracle koşumunda hazırlığı metadata zaman aşımıyla kesilen GeneratedKeyIT bu koşumda beş senaryosuyla geçti. Koşuma özgü retry, timeout veya izolasyon değişikliği yapılmadı. Önceki hata kaydı korunur ve yeni başarı eski zaman aşımının kök nedenini açıklamaz. Güncel tam native koşum da ayrı olarak 110 canlı senaryoyla başarılıdır. Bu sonuçlar hacim, düşük yetki, TCPS veya son artifact kabulü yerine geçmez.

## 2026-11-16 seçili siparişlerin paket kabulü

PortableOrderSelectionIT dördüncü geliştirme paketinin ayrı komut süreçleriyle çalıştırıldı. 05:07 koşumunda iki Main birim ve bir gerçek uçtan uca sipariş senaryosu geçti. Süre 1 dakika 5 saniyedir. Kanıt .local/portable-selected-orders-acceptance.log dosyasıdır. Bu kabul yeni ürün davranışı eklemedi.

Kaynakta dört sipariş, iki müşteri, üç ürün ve dört satır vardı. Profil yalnız 101 ve 102 numaralı siparişlerin müşteri ve satır üzerinden ürün yollarına izin verdi. Ters müşteri siparişleri ilişkisi tanımlı olmasına rağmen bu yola devam izni verilmedi. Şifreli paket bağımsız açılıp tam altı kayıt doğrulandı. Aynı müşterinin 103 numaralı siparişi, diğer müşterinin 104 numaralı siparişi ve bunların bağımlılıkları pakete girmedi.

Müşteri ve ürün için hedefte aynı eski ID altında farklı iş kayıtları vardı. Yeni kayıt kararıyla her iki tabloda 100 üretildi. İki siparişin hedef ID kümesi 100 ve 101 oldu. Satırların ORDER_ID ve PRODUCT_ID bağlantıları, birleşik anahtarları ve özgün LINE_VALUE değerleri bağımsız JOIN ile doğrulandı. Eski hedef sipariş 900, müşteri 1, ürün 7 ve satır 900/9 korunmuştu. Bütün tablo sayıları ayrıca kontrol edilerek fazla veya bağlantısız kayıt gizlenmedi.

Günlükte COMMITTED, altı tahsis, altı gerçek eşleme ve altı son görüntü doğrulandı. Reconcile OBSERVED_AFTER verdi. Gerçek veritabanı sırrıyla tekrar apply engellendi. Son sequence okumaları müşteri ve üründe 101, siparişte 102 oldu. Kaynak tablo sayıları değişmedi. Son artifact üretimi ve kalan kabul kapıları ayrıca açıktır.

## 2026-11-16 paket girdileri ve unique çakışması kabulü

PortableInputSafetyIT dördüncü geliştirme paketinin ayrı komut süreçleriyle çalıştırıldı. 05:16 koşumunda iki Main birim ve iki gerçek Oracle senaryosu geçti. Süre 1 dakika 20 saniyedir. Kanıt .local/portable-input-safety-acceptance.log dosyasıdır. Test yardımcı tipi eksikliği önceden izole javac derlemesinde .local/portable-input-safety-helper-red.log dosyasına kaydedildi. Ürün kaynakları değiştirilmedi.

İlk senaryoda kaynak ID 1 altındaki iş anahtarı hedefte ID 90 tarafından kullanılıyordu. Rapor VERIFIED ve BUSINESS_MATCH ile tek adayı gösterdi. Açık iş değerleri rapora girmedi. INSERT_NEW kararı plan veya workspace oluşturmadan reddedildi. Aynı önizlemede açık SKIP_REUSE kararı planlandı ve commit edildi. Hedefte iki eski kayıt aynen kaldı. Son NEXTVAL 100 oldu. Yeni ID seçimi unique engelini gizleyemedi.

İkinci senaryoda geçerli paket ve uygulanabilir INSERT_NEW planı önce gerçek komutlarla oluşturuldu. Test yardımcısı PackageAcceptanceMutations dört ayrı dosya üretti. Bozuk GCM etiketi için parça özeti yeni baytlara göre hesaplandı ve manifest yeniden geçerli imzalandı. Böylece yalnız eski hash uyuşmazlığı sınanmadı. Bozuk PS256 imzası geçerli JWE ile yeniden şifrelendi ve JWE'nin açılabildiği doğrulandı. Eksik parça geçerli kapsayıcıyla, kesilmiş dosya son bayt çıkarılarak üretildi.

Beşinci girişte aynı alıcı kimliğine farklı gerçek RSA özel anahtarı olan, başarıyla açılabilir PKCS12 deposu kullanıldı. Güvenilir gönderen anahtarı değişmedi. Bütün apply girişimlerinde gerçek veritabanı sırrı sağlandı. Beşi de kod 2 ile, boş normal çıktıyla ve workspace oluşturmadan reddedildi. Her girişimden sonra eski hedef bağımsız okundu. Son NEXTVAL 100 oldu. Özgün paket aynı planla daha sonra commit edildi ve gerçek yeni ID 101 doğrulandı. Bu pozitif kontrol, test ortamının veya bağlantının baştan bozuk olmadığını gösterdi.

## 2026-11-16 yeniden kullanım ve dışlama paket kabulü

PortableDecisionEffectsIT 05:18 koşumunda dördüncü paketin ayrı süreçlerinde geçti. İki Main birim ve bir uçtan uca senaryo çalıştı. Süre 41 saniyedir. Kanıt .local/portable-decision-effects-acceptance.log dosyasıdır. Ürün kaynakları değiştirilmedi.

Kaynakta iki parent ve iki child vardı. İlk parent açık SKIP_REUSE ile hedef ID 90'a bağlandı. Hedefteki farklı NOTE değeri korundu. Bu parent'ın yeni child kaydı ID 100 ve P_ID 90 ile geldi. İkinci parent ve onun child kaydı ayrı SKIP_EXCLUDE kararlarıyla dışlandı. Önce ikinci parent dışlanırken child için INSERT_NEW istenen plan reddedildi. Plan ve workspace oluşmadı. Dışlama düzeltildikten sonra plan iki SKIP_EXCLUDE, bir SKIP_REUSE ve bir INSERT_NEW kararıyla oluşturuldu.

Bağımsız sorgular yalnız hedef parent 90 ve eski parent 99 ile yeni child 100 ve eski child 999 kayıtlarını buldu. Günlük dört kararı, iki tahsisi, iki gerçek eşlemeyi ve iki son görüntüyü içerdi. İlk parent eşlemesinin REUSED ve gerçek hedef anahtarının 90 olduğu doğrulandı. Dışlanan iki kaynak için eşleme oluşmadı. Parent sequence NEXTVAL 100, child sequence NEXTVAL 101 oldu. Böylece dışlama yeni kayıt üretmedi ve yeniden kullanım parent sequence tüketmedi.

05:20 tarihinde ./mvnw.cmd -B verify standart kapısı 238 birim testiyle geçti. Hata veya atlama yoktur. Süre 47 saniyedir. Kanıt .local/operator-current-base-verification.log dosyasıdır. Güncel tam JDBC Oracle ve native koşumları ayrıca yukarıda kayıtlıdır. Sonraki paketleme ve kabul sonuçları kaynak görüntüsü değişmeden ayrı tarihli kabul kaydında tutulacaktır. Bu standart kapı hacim veya DBA hazırlığı gerektiren sonuçları tamamlamaz.

## 2026-11-16 gerçek commit yanıtı ağ kesintisi

PortableCommitResponseIT önce yazıldı. CommitReplyProxy ve CommitEntryPause yardımcıları bulunmadığı için izole javac derlemesi iki hata verdi. Kanıt .local/portable-wire-helper-red.log dosyasıdır. Ardından yalnız test kaynaklarına yerel TCP aracı ve JDI commit giriş denetleyicisi eklendi. Üretim Java kaynakları değiştirilmedi.

05:47 koşumunda iki Main birim ve iki gerçek ağ senaryosu geçti. Komut -Pportable-it -DforkCount=1 -Dtest=MainTest -Dit.test=PortableCommitResponseIT ile paket 5'in açılmış runtime ve uygulamasını kullandı. Süre 1 dakika 32 saniyedir. Kanıt .local/portable-wire-commit-response.log dosyasıdır. Test derlemesi 119 kaynak dosyasını kapsadı.

Kesintisiz yerel aracı kontrolünde gerçek apply COMMITTED ve kod 0 verdi. Diğer senaryoda gerçek commit metoduna girişte bütün ürün thread'leri JDI ile askıya alındı. Sunucu yanıtını bekletme kapısı kuruldu ve ürün serbest bırakıldı. Aracı gerçek sunucu baytlarını tutarken bağımsız bağlantı yeni parent 100 ve ona bağlı child 100/1 kaydını gördü. Ürün süreci hâlâ çalışıyordu. Yalnız bundan sonra aracının kendi soketleri kapatıldı. Süreç öldürülmedi veya SQLException enjekte edilmedi.

Ürün gerçek bağlantı hatasını işledi, kod 4 ile çıktı ve günlüğün son kalıcı durumu COMMIT_UNKNOWN oldu. İki tahsis, iki gerçek eşleme ve iki son görüntü doğrulandı. Eski kontrol parent ve child korundu. Reconcile OBSERVED_AFTER gösterse de commitProvenByObservation false kaldı. Gerçek bağlantı sırrıyla tekrar apply ve belirsiz çalışma temizliği engellendi. Günlük değişmedi. Son NEXTVAL 101 oldu.

Bu test paket 5 üretildikten sonra eklendi. Paket 5'in kaynak ağacı özeti yeni testleri veya bu belgeyi içermez. Önceki paket kabul raporu değiştirilmedi. Ağ davranışı, resmi Java API kaynakları ve tekrar koşum komutu [ağ kabulü notundadır](operations/network-fault-acceptance.md). CREATE yetkisiz hesap, gerçek TCPS, 100.000 kayıt ve 64 MiB LOB kapıları ayrıca açık kalır.

05:50 standart ./mvnw.cmd -B verify koşumu 238 birim testiyle geçti. Hata veya atlama yoktur. Süre 46 saniyedir. Kanıt .local/operator-wire-base-verification.log dosyasıdır. Üretim Java dosyalarının tamamı bağımsız inceleme envanteriyle hâlâ eşleşir. Yerel acceptance.env dosyasındaki beş NOCREATE ve dokuz TCPS alanının hiçbiri doldurulmamıştır. Bu kontrol sır içeriğini raporlamadı.

## 2026-11-16 plan denetimi ve JDBC özel TCPS güveni

İlk beş görevde güncellenmemiş kutular dahil 55 kontrol kaynak, gerçek test kapsamı ve commitler üzerinden eşlendi. 49 kontrol doğrulandı. Altısı kısmi, açık veya geçmiş kayıt açısından eksik kaldı. Geçmiş ilk başarısız test kayıtları bulunmayan 1.2 ve 3.2 kutuları geriye dönük onaylanmadı. Gerçek CREATE yetkisiz hesap ve başka hesap nesnesine erişim reddi, kapasite ve son kabul kapıları açık tutuldu. Eşleme [denetim kaydındadır](operations/implementation-audit.md).

Denetimde TCPS protokol seçiminin özel kurum sertifikası yapılandırması sağlamadığı görüldü. Bağlantıya özel TlsProfile, kapalı operatör JSON'u ve OracleTlsContext eklendi. Dosya yolu, JKS veya PKCS12 türü ve sır referansı alınır. Güven deposu yalnız X.509 sertifika girdileriyle, 16 MiB ve 256 girdi sınırında yüklenir. Genel JVM güveni değiştirilmez. Özel bağlam OracleDataSource üzerinden yalnız o bağlantıya verilir. Eski altı parametreli bağlantı kurucusu ve TLS alanı olmayan JSON korunur.

Eski kodda özel TLS JSON kabulü başarısız oldu. Kanıt .local/tcps-operator-config-behavior-red.log dosyasıdır. Model ve okuma eklendikten sonra native komutların çok erken sır istediği ve Jackson'ın sayıdan metne dönüşümünü hâlâ kabul ettiği üç regresyon görüldü. Kanıt .local/tcps-native-guard-red.log dosyasıdır. Native özel güven yolu desteklenene kadar Main servisinde sır, workspace ve ID öncesi engel eklendi. Kanal doğrudan çağrıda da durur. Metin alanlarında sayı, boolean ve kayan nokta dönüşümü kapatıldı.

Gerçek loopback TLS testinde eski bağlayıcı özel güveni kullanmadığından dört senaryo başarısız oldu. Kanıt .local/tcps-custom-trust-red.log dosyasıdır. Bağlantıya özel bağlam eklendikten sonra 06:21 hedefli koşumunda 21 ayar ve 4 TLS testi geçti. Kanıt .local/tcps-custom-trust-green.log dosyasıdır. Yanlış CA ve parola, boş veya özel anahtarlı depo ve boyut aşımı denetlendi. Sırlar temizlendi, genel SSL ayarı ve varsayılan bağlam değişmedi.

Yerel TLS sunucusu Oracle protokolü uygulamaz. Bu sonuç gerçek Oracle TCPS kabulü değildir. Native wallet ve karşılıklı TLS tamamlanmadı. Üretim dosya sayısı 194 oldu. Bağımsız TLS aşama incelemesi doğrulanmış Critical, Important veya Minor bulgu bildirmedi. [İnceleme kaydı](reviews/2026-11-16-tcps-trust-review.md) bu yedi dosyanın kimliğini ve kapsam sınırını içerir. İnceleme sonrasında yalnız test kaynaklarına teslim edilen TCPS örneği ve 256/257 girdi sınırı kontrolleri eklendi. Bu son iki test henüz ayrı koşum sonucu olarak kaydedilmedi.

Yeni üretim kaynaklarıyla tam Oracle regresyonu .local/operator-tcps-trust-oracle-regression.log dosyasına başlatıldı. Önceki 238/212/110 koşumları veya paket 5 bu üretim değişikliğinin son dağıtım kanıtı sayılmaz. Tam native regresyon, yeni artifact ve gerçek TCPS ortamı ayrıca doğrulanacaktır.

## 2026-11-16 TCPS güveni ve native doğrulama

Oracle özel güven deposu değişikliği sonrası geniş Oracle koşumu 06:38'de tamamlandı. `.local/operator-tcps-trust-oracle-regression.log` 253 birim ve 212 gerçek Oracle entegrasyon testinde sıfır hata gösterdi. Sonradan eklenen iki sınır ve örnek testi bu koşumun derlemesinde yoktu. Ardından hedefli koşumda OperatorConfigTest 22 ve OracleTlsConnectionTest 5 testle geçti. Bu sonuç gerçek Oracle TCPS kabulü değildir.

Native özel güven için yeni uygulama planı `docs/superpowers/plans/2026-11-16-native-tcps-trust.md` içindedir. İkinci wallet ayarı yerine mevcut JKS veya PKCS12 sertifikalarından yalnız sertifika içeren SSO üretilir. Hedefe kitaplık veya nesne kurulmaz. oraclepki 23.26.4.0.0 operatör uygulamasının bağımlılığıdır. Kaynak POM FUTC lisansı bildirir ve JAR META-INF/license.txt dosyasını içerir.

Gerçek istemci RED koşumu dört testte iki doğru güven el sıkışmasının başarısızlığını gösterdi. İlk üretim bağlantısından sonra SQL*Plus iki depo türünde doğru ve yanlış güveni ayırdı. SQLcl doğru güven kontrolü başarısız kaldı. Bu nedenle native değişiklik henüz tamamlanmış sayılmaz. Hata incelemesi yalnız loopback ve sentetik test kimlikleriyle sürer. Gerçek ortam parolaları araştırma çıktısına taşınmaz.

Kullanıcı ayrı CREATE yetkisiz hesabın ve gerçek TCPS uç noktasının henüz bulunmadığını, DBA tarafından hazırlanacağını bildirdi. Bu iki kabul kapısı açık kalır. Hacim ve son paket kabulü de kapanmadı. Madde 12 için commit veya push yapılmadı.

Native TCPS hedefli GREEN koşumu 06:49:15'te 28 birim ve 4 gerçek istemci testiyle geçti. İki istemci JKS ve PKCS12 için doğru ve yanlış güveni ayırdı. SQLcl'deki önceki başarısızlığın kökü test sunucusunun 5 saniyelik kabul sınırıydı. Güven deposu sonrası SQLcl başlangıcı 4381 ms sürdü ve TLS bağlantısı öncesinde test sunucusu beklemeyi bitirdi. Testin kabul sınırı iki ayrı ürün adımının 12 saniyelik sınırına uygun 25 saniye yapıldı. Ürünün bekleme süresi değişmedi. Kayıt `.local/native-tcps-trust-timing.log` ve son hedefli kayıt `.local/native-tcps-trust-green.log` içindedir.

Sertifika tekrarları için ayrı test önce başarısız oldu. Aynı sertifikanın farklı alias değerleri wallet'a bir kez alınır. 256 alias içindeki iki farklı sertifika bağımsız SSO okuyucuda tam iki sertifika olarak doğrulandı. Özel anahtar veya varsayılan CA eklenmedi. Sekiz dosyalı bağımsız incelemede doğrulanmış üretim kusuru bulunmadı. Kapsam, özetler, sınırlar ve dışarıda bırakılan davranışlara ilişkin kararlar `docs/reviews/2026-11-16-native-tcps-review.md` içindedir.

Geniş native koşum 256 birim testini geçti ve gerçek istemci entegrasyonları sürüyor. Yeni ortak depo okuyucusu ve PKI bağımlılığı için tam Oracle regresyonu ve yeni taşınabilir artifact kabulü henüz sonlanmadı. Önceki 253/212 sonucu yeni native kaynak görüntüsünün son kabulü diye kullanılmaz.

2026-11-16 kaynak taramasında 365 Git kapsamındaki dosyada bilinen token ve seçili token veya özel anahtar desenleri için eşleşme bulunmadı. Java yazar ve tarih alanlarında eksik dosya görülmedi. Sekiz üretim dosyası bağımsız inceleme özetleriyle aynı kaldı. Bu sınırlı tarama bütün güvenlik kabulünün yerine geçmez. README mevcut CLI, JDBC ve native davranışını ve açık DBA kapılarını gösterecek şekilde güncellendi. Tam native koşum 256 birim ve ilk 59 entegrasyon senaryosunu geçti, kalan entegrasyonlar sürüyor. Sonuç henüz tam koşum başarısı sayılmaz.

2026-11-16 07:12:20 tam native regresyon tamamlandı. `.local/operator-native-tcps-full-regression.log` 256 birim ve 114 gerçek native entegrasyon testinde sıfır hata ve atlama gösterdi. Koşum 22 dakika 10 saniye sürdü. Yeni özel TCPS kontrolleri ve önceki TCP, karar, sabit ID, gerçek dosya çağrısı, şema ve son görüntü kontrolleri aynı koşumdadır.

Önceki 192 Java dosyası envanteriyle karşılaştırmada 187 dosya aynı, beş dosya değişmiş ve iki dosya yeni bulundu. Değişen ve yeni yedi Java dosyasının tamamı yeni TCPS incelemesinin kapsamındadır. POM ile birlikte sekiz dosya inceleme özetini korur. Bu karşılaştırma eski incelemenin bütün dosyaları tek tek okuduğu iddiası değildir.

Yeni test aracı NativeTlsRuntimeAcceptance paket runtime ve üretim JAR kökenini zorunlu tutar. JUnit ve test sınıfları yalnız kabul aracına aittir. Gerçek SQL*Plus ve SQLcl ile doğru veya yanlış özel güven kontrolleri son paket üzerinde bu araçla ayrıca çalıştırılacak. Araç ilk geniş native derlemeden sonra eklendi. Derlemesi ve çalıştırılması henüz bu sonuçta kanıtlanmış değildir. Güncel tam Oracle regresyonu başlatıldı. Son paket ve dış ortam kapıları açık kalır.

2026-11-16 07:27:44 güncel üretim kodunun tam Oracle regresyonu tamamlandı. `.local/operator-native-tcps-oracle-full-regression.log` 256 birim ve 212 Oracle entegrasyon testinde sıfır hata ve atlama gösterdi. Koşum 14 dakika 53 saniye sürdü. OracleTlsContext ortak depo okuyucusu, PKI bağımlılığı ve yeni test aracının derlemesi bu kaynak görüntüsündedir. Aynı üretim kaynakları tam native koşumda 256 birim ve 114 entegrasyonu da geçti.

Geliştirme paketi 6 için kaynak ve belgeler bu noktada sabitleniyor. Yeni paket ve ZIP yeni klasörlerde üretilecek. Önceki paketler korunur. Paket 6 henüz oluşturulmadı ve kabulü tamamlanmadı. Sonraki artifact test kanıtı kaynak ağacını tekrar değiştirmeden ayrı yerel raporda izlenecek. Bu sabitleme son sürüm adayı veya madde 12 tamamlandı anlamına gelmez. Ayrı düşük yetkili hesap, gerçek Oracle TCPS ve tam hacim kapıları açık kalır.
