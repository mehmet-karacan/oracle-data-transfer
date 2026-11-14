# Oracle Data Transfer anahtar eşleme

Author: Mehmet KARACAN
Date: 2026-11-14

Bu belge sekizinci maddede tamamlanan eşleme bileşenlerini ve sonraki aşamalarla sınırlarını açıklar. Buradaki yazıcı alt bileşeni tek başına operatör yükleme komutu veya transaction yöneticisi değildir.

## Plan ve kayıt kapsamı

`KeyMappingStore` tek `ExecutionPlan` için oluşturulur. Paket UUID, karar planı özeti, hedef kimliği, tam kaynak kimliği ve sıralı hedef anahtarı korunur. Kayıt kimliği yalnız hash ile temsil edilmez. Eşleme ayrıca PK, unique ve ilişki kolonlarının hedef değerlerini taşır. Böylece PK dışındaki unique tuple referansları da dönüştürülebilir.

`ALLOCATED` bilinen hedef değerlerini, `REUSED` yazılmadan kullanılan mevcut kaydı, `WRITTEN` ise INSERT sonrası eşlemeyi belirtir. `WRITTEN` commit edildiği anlamına gelmez. Aynı kaynak yeniden atanamaz. `ALLOCATED` yalnız aynı değerlerle `WRITTEN` durumuna ilerler. Hedef unique tuple'ını iki kaynağın kullanması reddedilir. Tahsis, plan ve korunacak mevcut hedef referans değerleri ayrıca denetlenir.

Bu depo bellektedir. Şifreli journal ve çökme sonrası geri yükleme henüz bu bileşenin sağladığı özellikler değildir.

## Bağımsız anahtar tahsisi

`KeyAllocator(OracleSession, KeyMappingStore)` canlı hedef metadata özetini planla karşılaştırır ve autocommit kapalı oturum ister. `allocate(SourceRowId)` aynı plan ve kaynak için bir kez tahsis yapar. Sequence yolu profildeki mevcut sequence üzerinde `NEXTVAL` okur. `MAX(ID)+1`, sequence oluşturma veya yeniden ayarlama kullanmaz. Ayrılan değerler rollback sonrasında geri dönmez.

Identity veya anahtarı değiştiren onaylı trigger için sayı tahmin edilmez. `AllocationResult.pendingColumns` gerçek INSERT sonucunu bekleyen kolonları taşır. Hedef kaydın bu kolonları INSERT değerlerinden çıkarılır. Gerçek sonuç alınmadan bu parent anahtarını isteyen child dönüşümü reddedilir.

Üreteçsiz anahtarlar korunabilir. Sequence ile yönetilen kaynak anahtarını korumak için değişmemiş, global, NOCACHE ve döngüsüz bir sequence gerekir. Kontrol bir NEXTVAL değeri tüketir ve korunacak değerin bundan sonraki aritmetik dizide bulunmadığını doğrular. DEFAULT varsa aynı sequence'e doğrudan başvurmalıdır. Cache kullanan veya farklı DEFAULT üreteci olan koruma isteği reddedilir. Scalable, sharded ve oturuma özel sequence kipleri desteklenmez.

Bu kontrol başka uygulamaların önceden ayırdığı değerleri veya sonradan yapılan sequence değişikliklerini kanıtlamaz. Canlı unique kontrolü ve veritabanı constraint'leri ayrıca gerekir. Sequence otomatik ileri alınmaz, sıfırlanmaz veya yeniden oluşturulmaz.

`ColumnRule.targetGenerated=true`, skaler kolonun INSERT sırasında hedefte üretilmesini ister. Kolon dahil edilmiş ve maskesiz olmalıdır. Metadata üzerinde identity, INSERT trigger veya NULL olmayan DEFAULT ifadesi bulunmalıdır. Kayıt anahtarında bu seçim IDENTITY_OR_TRIGGER stratejisiyle uyuşmalıdır. Ek üretilen alanlar açıkça işaretlenir. Önceki profillerde alanın bulunmaması false anlamına gelir ve false alanı JSON'a eklenmez.

## Referans dönüşümü

`ReferenceRewriter` tam paket satırını alır, anahtar projeksiyonunun karar planıyla aynı olduğunu denetler ve yeni `TargetRow` üretir. Kaynak satır değiştirilmez. Parent'ın farklı hedef ID'si, referenced unique değerleri ve bileşik PK içindeki parent parçaları alt kayıtlara taşınır.

Kolon bağımlılıkları açık bir yığınla çözülür. Uzun zincirler Java çağrı yığınına yüklenmez. Aynı eşleme deposu için çözülmüş kolonlar yeniden kullanılır. Bu bileşenler bir aktarım oturumunda tek iş parçacığıyla kullanılır.

UPDATE için yalnız operatörün seçtiği alanlar yazma listesine girer. Diğer değerler hedef ön görüntüsünden gelir. Hedefte üretilen olarak işaretlenmiş kolon güncelleme listesine alınamaz. Gerçek UPDATE yürütücüsü transaction maddesine aittir. SKIP_REUSE hiçbir kolonu yazmaz. INSERT_PRESERVE sonucunda stable key değişiyorsa açık hata verilir. CHAR ve NCHAR boşluk dolgusu aynı Oracle anahtarını temsil ediyorsa değişiklik sayılmaz. Birleşik anahtarın parent parçasını değiştiren yeni kayıt için COMPOSITE ve INSERT_NEW kullanılır.

Kaynak ID korunurken ayrı bir unique kolon yeniden üretilebilir veya parent eşlemesiyle değişebilir. Plan bu olasılığı değerlendirir. Değişmeyecek unique çakışması engellenir. `MappedConflictChecker`, dönüşmüş ve bilinen PK, unique constraint ve unique indeks değerlerini mevcut transaction içinde hedefle karşılaştırır. Önizlemenin eski SCN görüntüsünü kullanmaz. UPDATE ve SKIP_REUSE için yalnız seçilmiş hedefin kendisini çakışma listesinden çıkarır.

Bu sorgu kilit almaz. Kontrol ile yazım arasında başka oturumun oluşturduğu çakışmayı veritabanı constraint'i yakalar. INSERT sonucunu bekleyen değerler önceden sorgulanamaz. Hata bütün transaction için geri alma gerektirir.

## Gerçek INSERT ve üretilen değerler

`OracleInsertWriter` hedefi ilk yazımdan önce doğrular ve bilinen dönüşmüş çakışmaları LOB kaynağı ayırmadan kontrol eder. Tek satır için bind parametreli INSERT kullanır. RETURNING hem skaler referans kolonlarını hem hedefe bırakılan ek kolonları okur. Üretilmesine izin verilen pending kolonlar dışında değişen referans değeri hata sayılır. Gerçek anahtar alındığında eşleme WRITTEN olur. Aynı kayıt bu yazıcıyla tekrar eklenemez.

BLOB, CLOB ve NCLOB için mevcut codec'in geçici locator yolu kullanılır. Locator kaynakları başarılı yazımda ve hata durumunda kapatılır. EMPTY_BLOB ardından ikinci UPDATE yoluna geçilmez. [Oracle JDBC DML returning sınırları](https://docs.oracle.com/en/database/oracle/oracle-database/19/jjdbc/Oracle-extensions.html) gereği bu yol batch update veya stream bind kullanmaz.

Yazıcı commit veya kendi başına bütün aktarımın rollback işlemini yapmaz. Hata bütün işlem akışını durdurmalı ve transaction yöneticisi geri almalıdır. Hata alan aynı depo ve yazma oturumu yeni deneme için kullanılmamalıdır. SERIALIZABLE başlatma, mevcut hedef kayıtlarını kilitleme, journal ve son değer doğrulaması uygulama maddesinde tamamlanacaktır.

## Kayıt döngüleri

`DependencyOrder` kayıt grafiğinin güçlü bağlı gruplarını hesaplar. Bir tablonun kendine FK vermesi her kayıt grubunun döngülü olduğu anlamına gelmez. Döngüsüz gruplarda parent önce gelir. SKIP_REUSE ve SKIP_EXCLUDE kayıtları yazma gruplarından ayrılır.

Gerçek kayıt döngüsünde INSERT sonucunu bekleyen identity veya trigger anahtarı varsa sıralama reddedilir. İlgili fiziksel FK'lar etkin, doğrulanmış ve DEFERRABLE olmalıdır. Mantıksal bir ilişkide fiziksel FK yoksa ertelenecek constraint de yoktur. Bütün gerekli bağımsız anahtarlar yazımdan önce ayrılmalı ve birleşik anahtarlar çözülebilmelidir.

`ConstraintDeferral` yalnız sıralamanın belirlediği mevcut FK adları için `SET CONSTRAINTS ... DEFERRED` çalıştırır. Son kontrolde aynı FK'ları `IMMEDIATE` yapar. Constraint kapatma, DDL ve bütün constraint'leri erteleme uygulanmaz. Bu davranış [Oracle transaction içi constraint erteleme sözleşmesine](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/SET-CONSTRAINTS.html) dayanır.

## Açık işler ve kanıtın sınırı

Mevcut canlı testler sequence tahsisini, mevcut parent'ın ID ve unique değerlerini, birleşik anahtarın alt kayda taşınmasını, gerçek identity/trigger ID'sini ve LOB yazımını kapsar. Karma plan gerçekten yazılmış, üç child kaydının iki ayrı parent anahtarına bağlantısı ve birleşik FK'lı grandchild kaydı JOIN ile doğrulanmıştır. Hedefte önceden bulunan child değişmemiştir.

Gerçek unique hatasında geçici locator'ların kapandığı doğrulanmıştır. İki kayıttan oluşan self FK döngüsü ertelenerek yazılmış, IMMEDIATE kontrolünden geçirilmiş ve test sonunda geri alınmıştır. Ayrı bir testte eksik parent içeren ertelenmiş kayıt IMMEDIATE kontrolünde ORA-02291 ile reddedilmiştir.

Koruma stratejisi, dönüşmüş çakışma taraması ve ek üretilen kolon sözleşmesi uygulanmıştır. 2026-11-14 temiz regresyonunda 134 birim ve 127 canlı Oracle testi geçti. Başarısız ve atlanan test yoktur. Ulusal karakter RETURNING parametreleri CHAR veya VARCHAR türü ile FORM_NCHAR üzerinden kaydedilir. Bu kullanım [Oracle JDBC ulusal karakter sözleşmesiyle](https://docs.oracle.com/en/database/oracle/oracle-database/19/jjdbc/JDBC-reference-information.html) uyumludur ve gerçek Türkçe değerlerle sınanmıştır.

Büyük hacim kabulü son kabul maddesinde ölçülecektir. Metadata ve önizlemeden sonra başka bir oturumun yaptığı veri değişikliğine karşı transaction güvencesi henüz sunulmaz. Transaction yönetimi ve şifreli journal sonraki maddelerdir.
