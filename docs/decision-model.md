# Oracle Data Transfer karar modeli

Author: Mehmet KARACAN
Date: 2026-11-14

Bu belge kayıt kararlarını, önizleme bağlarını, kaynak bağımlılıklarını ve değişmez planın oluşturulmasını açıklar. `DecisionPlanner` doğrulanmış paket ile kararları birleştirerek `ExecutionPlan` üretir. Plan henüz gerçek ID tahsisi veya veritabanına yazma yapmaz. Dönüşmüş gerçek değerlerin hedefte yeniden doğrulanması eşleme ve uygulama aşamalarına aittir.

## Açık kayıt kararları

| Karar | Amaç |
| --- | --- |
| SKIP_REUSE | Önizlemede doğrulanmış mevcut hedefi yazmadan kullanmak |
| SKIP_EXCLUDE | Kaydı açıkça aktarım dışında bırakmak |
| UPDATE | Doğrulanmış hedefte yalnız seçilmiş kolonları güncellemek |
| INSERT_NEW | Profilin tanımladığı yeni anahtar stratejisini değerlendirmek |
| INSERT_PRESERVE | Çakışmayan kaynak anahtarıyla eklemeyi değerlendirmek |

`RowDecision` kaynak kimliğini, varsa seçilen hedefi, güncellenecek kolonları ve NULL ile silmeye izin verilen kolonları tutar. `DecisionRules` farklı hedef seçimini, doğrulanmamış kaydın yeniden kullanılmasını, PK ve referans verilen unique anahtar güncellemesini reddeder. Birleşik fiziksel FK güncellemesinde bütün kolonlar birlikte seçilmelidir. NULL izni yalnız seçilmiş güncelleme kolonlarına verilebilir. Boş LOB, NULL değildir.

`INSERT_NEW` diğer unique çakışmalarını otomatik çözmez. `DecisionRules` yalnız kayıt kararının temel koşullarını denetler. Bağımlılık kararları, gerçek yeni anahtar üretimi ve dönüşümden sonra oluşacak unique tuple'lar planlama ve eşleme aşamalarında ayrıca doğrulanmalıdır.

## Önizleme ve karar bağları

`DecisionSet` sürümü 1'dir. `revision` pozitif olmalıdır. Paket, profil ve önizleme SHA-256 özetleri ile hedef kimliği zorunludur. Aynı kaynak kayıt için iki karar reddedilir. Düzenleme sırasında eksik karar tutulabilir ancak plan bütün paket kayıtları için açık karar gerektirir. Paket dışındaki kararlar reddedilir.

`PreviewHashes.preview` paket, profil ve metadata özetlerinin yanında hedef SCN değerini, trigger onaylarını, gelen referans kataloğunu, eşleşme adaylarını, ön görüntüleri ve kolon farklarını da bağlar. Aynı şema ve SCN altında bir ön görüntü değişirse karar bağı değişir. Önizleme özeti akışla hesaplanır. Tekil hedef ön görüntüsü bir kez özetlenir ve aynı hedefi bulan diğer kurallar bu özeti kullanır.

`DecisionHashes` eylem, hedef seçimi, kolon izinleri ve revision bilgisini özetler. Kolon izin kümelerinin sırası sabitlenir. Önizleme kayıt sırası ve karar listesi sırası özetin parçasıdır. `DecisionBindings` farklı hedef veya farklı önizlemeye ait kararları reddeder. Paket içeriğinin ve canlı hedefin tekrar doğrulanması yürütme aşamasının ayrıca yapması gereken kontroldür.

`ExecutionPlan.requireCurrent` güncel önizleme, güncel operatör kararları ve doğrulanmış paketle plan bağını tekrar karşılaştırır. Paket UUID, paket içeriği, profil veya karar revision değişirse eski plan kullanılamaz. Çağıran bileşen eski planın içindeki kararları güncel kararlar gibi sunmamalıdır. Canlı hedefin yeniden okunması bu çevrimdışı metodun yaptığı bir işlem değildir.

## Karar akışı sözleşmesi

`DecisionCodec` sürüm 1 için UTF-8 NDJSON akışı okur ve yazar. İlk satır `formatVersion`, `revision`, `packageHash`, `profileHash`, `previewHash`, `target` ve `rowCount` alanlarını taşır. Sonraki satırlar tam olarak `rowCount` adet `RowDecision` içerir. Her satır LF ile biter. Başlık ve kayıt alanları kapalıdır. Bilinmeyen, eksik veya yinelenen alanlar, tür dönüştürme denemeleri, geçersiz UTF-8, yinelenen kaynak kararları ve fazladan içerik reddedilir.

Her satır en fazla 1 MiB ve kayıt sayısı en fazla 100.000 olabilir. Çağıran bileşen toplam byte sınırı verir. Bu sınır 1 GiB üst sınırını aşamaz. Okuyucu bir JSON ağacında bütün belgeyi toplamaz. Bir satırı işler, tipli kararı karar listesine ekler ve sonraki satıra geçer. Sınırlar ölçülmüş kapasite garantisi değildir.

Codec dosya oluşturmaz, verilen akışları kapatmaz ve kendi başına şifreleme yapmaz. Kaynak anahtarlarını içeren bu akış kalıcı saklamada şifreli journal içinde kullanılmalıdır. Şifreli karar saklama journal maddesinde tamamlanacaktır. Genel loglar karar değerlerini ve ön görüntüleri içermez.

## Profil dışından gelen referanslar

`OracleReferenceReader` önce `SYS.DBA_CONSTRAINTS` ve gereken `SYS.DBA_CONS_COLUMNS` alanlarını yalnız seçilmiş parent tablolar için sorgular. Erişim varsa katalog tam olarak işaretlenir. ORA-00942 veya ORA-01031 durumunda görünür ALL sözlük verisi okunur ve katalog kısmi olarak işaretlenir. Başka sorgu hataları kısmi başarıya çevrilmez. Ürün GRANT veya DDL çalıştırmaz.

Tam katalogda referans verilen unique kolonlar güncellemeden korunur. Kısmi katalogda görünmeyen bir çocuk tablonun olmadığı kanıtlanamadığından bütün unique constraint kolonları korunur. PK ve kayıt kimliği her durumda korunur. Bu ayrımın temeli [Oracle ALL_CONSTRAINTS ve DBA_CONSTRAINTS kapsamıdır](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_CONSTRAINTS.html).

Gelen referanslar önizleme öncesinde ve sonrasında karşılaştırılır. Değişiklik önizlemeyi durdurur. Katalog görünürlüğü de önizleme özetine girer. Bir katalogda en fazla 10.000 gelen ilişki kabul edilir. Daha büyük bir katalog açık hata verir. Bu sınır performans kabul sonucu değildir.

## Kayıt bağımlılıkları

`DependencyGraph` kaynak metadata içindeki gerçek FK'ları, profilde dolaşım yolu olarak seçilmiş olup olmadıklarından bağımsız olarak değerlendirir. Açık mantıksal ilişkiler de aynı grafa eklenir. Dolaşım yönü parent'tan child'a olsa bile yazma bağımlılığı child kaydından parent kaydına kurulur. Parent, kaynak PK'siyle sınırlı değildir. Referans verilen birleşik unique tuple üzerinden de bulunur.

Kısmi NULL FK bir bağımlılık oluşturmaz. Tam dolu tuple için tek parent gerekir. Eksik veya birden fazla parent bir sorun olarak saklanır. Grafiğin kurulması herhangi bir kaydı otomatik dışlamaz.

`DependencyValidator` eklenen kayıtların bütün dolu ilişkilerini ve UPDATE kararının seçilmiş FK alanlarını kontrol eder. SKIP_REUSE veya FK alanlarına dokunmayan UPDATE kararı, kaynak parent kaydının da yazılmasını gerektirmez. Bir parent dışlanırsa ona yazılacak referansı olan çocuk açık sorun olarak kalır. Operatör çocuğu da açıkça dışlayabilir. Bir çocuğun dışlanması paylaşılmış parent veya başka seçilmiş çocuğu kendiliğinden dışlamaz.

Çevrimdışı tuple karşılaştırmasında Oracle NUMBER normalleştirmesi ve saat dilimli değerlerin UTC anı eşitliği kullanılır. CHAR ve NCHAR alanlarında yalnız sondaki normal boşluk dolgusunun farkı kaldırılır. Bütün boşluklardan oluşan değer NULL sayılmaz. VARCHAR2 ve NVARCHAR2 sonunda boşluk korunur. Binary dışındaki kaynak ilişki collation kuralları çevrimdışı eşleme için henüz doğrulanmadığından açıkça reddedilir. CHAR karşılaştırması ve birleşik unique referansı gerçek Oracle verisi ve Oracle JOIN sonucu ile test edilmiştir.

## Planlama ve çakışma etkileri

Planlayıcı kayıtları doğrulanmış paketten okur. Tam satır üzerinden kolon kararını doğrular. Ardından yalnız PK, unique, FK, iş anahtarı ve mantıksal ilişki kolonlarını tutar. Bu anahtar projeksiyonları tam payload olarak kullanılamaz.

Mevcut hedefi kullanan UPDATE ve SKIP_REUSE kararları birlikte değerlendirilir. İki kaynak aynı hedefi bu şekilde kullanamaz. Bir kaydın açıkça dışlanması veya bağımsız yeni kayıt olarak eklenmesi ortak hedef sorununu çözebilir. Farklı unique kurallarının farklı hedefleri göstermesi ise belirsizlik olarak kalır. Hiçbir kaynak kayıt örtük olarak birleştirilmez.

Fiziksel kaynak FK bağımlılığı hedefte aynı kolonlara ve eşlenmiş parent tablosuna bağlanan etkin ve doğrulanmış FK gerektirir. Hedefte ek bir dolu FK yazılacaksa açık kaynak veya mantıksal ilişki eşlemesi gerekir. Mantıksal parent anahtarları güncellemeden korunur. Mantıksal birleşik FK güncellemesinde de bütün kolonlar birlikte seçilir.

`PlanKeyAnalysis` üretilecek ID'leri sembolik olarak temsil eder. Yeniden kullanılan parent kayıtların bilinen hedef anahtarlarını ve henüz üretilecek parent anahtarlarını aktif child ilişkilerine taşır. Çelişen kolon eşlemeleri ve çözülemeyen yeni anahtarlar planı engeller. Sequence değeri tüketilmez.

Değişmeyecek kolonlarda bulunan hedef unique çakışması yeni ID kararıyla gizlenemez. Birden fazla kaynak tablo aynı hedefe eşlendiğinde kaynaklar arasındaki unique çakışmaları da denetlenir. Birleşik unique tuple yalnız bütün parçaları NULL olduğunda bu denetimden çıkarılır. İki çocuk aynı henüz üretilmemiş parent sembolünü kullanıyorsa çocuk unique çakışması gerçek ID bilinmeden tespit edilir.

Farklı üretim sembolleri gerçek hedefte çakışmayacaklarının kanıtı değildir. ID tahsisinden sonra bütün dönüştürülmüş değerler yeniden kontrol edilmelidir. INSERT_PRESERVE şu aşamada herhangi bir hedef çakışması varken reddedilir. Bileşik anahtar stratejisi, döngü sırası, gerçek ID tahsisi, generated kolonlar ve DEFAULT ON NULL etkileri eşleme ve uygulama aşamasında tamamlanacaktır.
