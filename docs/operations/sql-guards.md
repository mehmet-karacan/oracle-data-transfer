# Oracle Data Transfer SQL kontrol blokları

Author: Mehmet KARACAN
Date: 2026-11-16

Bu belge açık SQL çıktısının veri ve nesne kontrol bileşenlerini açıklar. Bileşenler `render-sql` operatör komutuna bağlandı. Geniş kabul ve son dağıtım doğrulaması sürmektedir. Gözetimli SQL istemcisi yolu [SQL istemcisi rehberinde](sql-client-mode.md) açıklanır.

## Satır görüntüsü

`SqlImageGuard` verilen hedef kimliğini gerçek benzersiz anahtarla sorgular. Beklenen kolonlar metadata tipindeki değişkenlere alınır. NULL yönü ve skaler değerler karşılaştırılır. CHAR ve NCHAR hedef dolgusuyla işlenir. Metin 128 Unicode karakterlik parçalar halinde AL16UTF16 baytlarıyla karşılaştırılır. Oturum NLS ayarı harf farkını eşit sayamaz. RAW için uzunluk ve baytlar birlikte kontrol edilir. Saat dilimli timestamp için an, bölge veya offset kimliği karşılaştırılır.

Farkta `ODT_IMAGE_CHANGED` hatası yükseltilir. Eksik veya çoğul kayıt da blok hatasıdır. İsteğe bağlı `FOR UPDATE WAIT 30` mevcut kaydı kilitler. Blok veri yazmaz, commit yapmaz veya kayıt değerlerini istemci çıktısına basmaz. LOB iş değerleri bu kontrolün kapsamında değildir. Bir blok en fazla bir MiB, her SQL satırı en fazla 2000 UTF-8 bayt olabilir.

## Oturumda son görüntü saklama

`SqlPostimageGuard` bağımsız SQL çıktısının son kayıt kontrolü için geliştirilmektedir. Kayıt değerleri Oracle oturumunda okunur. Tablo, kolon sırası ve tipler sürümlü bir başlangıç özetine bağlanır. NULL işareti, dolu değer işareti, veri parçaları ve kolon bitişi ayrı bayt etiketleriyle SHA-256 zincirine eklenir. Metin AL16UTF16 biçiminde 128 Unicode karakterlik, RAW 512 baytlık parçalarla işlenir. Sayı açık ondalık ayırıcıyla, tarih ve timestamp açık biçim ve Gregorian takvimiyle özetlenir. Saat dilimli timestamp bölge ve offset kimliğini de içerir.

Özetler gerçek SQLPlus veya SQLcl CLOB bind değişkeninde 64 ASCII karakterlik kayıtlar olarak saklanır. Geçici CLOB kullanımı iş tablosunda LOB aktarımı desteği değildir. Kalıcı tablo veya procedure kurulmaz. Kayıt sırası atlanamaz, eksik veya fazla özet reddedilir. Son kontrolde aynı kolonlar yeniden okunur ve kaydedilmiş özet karşılaştırılır. Bu sayede açık üretim izni olan audit alanlarının sonraki yazımla değişmesi de kontrol kapsamındadır.

Bu bileşen iş DML'i veya commit göndermez. Özetleri ve değerleri ekrana basmaz. Geçici alan son kontrol sonrasında açıkça bırakılır. Oracle oturumunun kapanması geçici LOB kaynaklarını da bırakır. Bind davranışı [SQLPlus VARIABLE belgesinde](https://docs.oracle.com/en/database/oracle/oracle-database/21/sqpug/VARIABLE.html), özet işlevi [Oracle STANDARD_HASH belgesinde](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/STANDARD_HASH.html) açıklanır.

İlk canlı test, saat dilimli timestamp için yalnız Julian gün biçimi seçmenin takvim bağımsızlığını sağlamadığını gösterdi. Sentetik tarih incelemesi aynı değer için Thai Buddha oturumunda farklı gün gösterdi. TO_CHAR çağrısına açık Gregorian parametresi eklendi. Ardından gerçek native testte skaler farklar, NLS değişimi ve sonraki trigger'ın eski audit alanını değiştirmesi iki istemcide doğrulandı. Koşum kanıtı ilerleme kaydındadır. Bileşen testi son dağıtım kabulü yerine geçmez.

## Nesne tanımı

`SqlObjectGuard` tek bir TABLE, INDEX veya TRIGGER tanımını Oracle `DBMS_METADATA` üzerinden okur. Her çağrı kendi OPEN ve DDL dönüşüm handle'ını açar. Dönüşüm varsayılanları handle üzerinde sıfırlanır. TABLE ve INDEX için segment saklama ayrıntıları çıkarılır. Oturumun SESSION_TRANSFORM ayarı değiştirilmez.

Tanımın Oracle CLOB uzunluğu ve her parçasının SHA-256 değeri Oracle içinde hesaplanır. Okuma en fazla 500 UCS2 birimi ister. Sonraki konum, Oracle'ın döndürdüğü metnin LENGTH2 uzunluğuyla ilerler. Böylece emoji ortasından yeni okuma başlamaz. SQL kontrol bloğu aynı dönüşümü, parça konumlarını, gerçek uzunlukları ve özetleri yeniden karşılaştırır. Oluşturulan kontrol bloğu açık trigger gövdesini içermez. Owner ve nesne adı tırnaklanmış metin ifadesiyle taşınır. Algoritma ve nesne türleri kapalı izin listesindedir.

Tanım en fazla 1.048.576 Oracle karakteri olabilir. Üretilen blok ayrıca bir MiB ve 2000 UTF-8 bayt satır sınırına uyar. Tanım görünmüyorsa, metadata erişimi yoksa veya sınır aşılırsa kontrol üretilemez. Araç yetki vermez. Metadata almak için gereken mevcut erişim, kullanıcı hesabı için ayrıca doğrulanmalıdır.

Farkta `ODT_OBJECT_CHANGED` hatası yükseltilir. Geçici metadata CLOB'u ve metadata handle'ı kullanım sonunda bırakılır. Bu blok DDL metnini sorgular, DDL çalıştırmaz. Tablo, indeks veya trigger oluşturmaz ve transaction commit etmez.

Oracle API davranışı için resmi kaynak [DBMS_METADATA belgesidir](https://docs.oracle.com/en/database/oracle/oracle-database/19/arpls/DBMS_METADATA.html). Bu API'nin kullanılabilmesi CREATE yetkisiz hesapla son kabulün yapıldığı anlamına gelmez.

CLOB miktar ve konum parametrelerinin UCS2 birimleriyle ele alınması [Oracle LOB SQL davranışı belgesinde](https://docs.oracle.com/en/database/oracle/oracle-database/19/adlob/SQL-semantics-and-LOBs.html) açıklanır. Uzun emoji metni testi sabit adımla ilerleyen ilk uygulamada ORA-22831 üretti. Gerçek dönen uzunlukla ilerleme düzeltmesi aynı testle doğrulandı.

## Bütünleştirme sınırı

`SqlTableInventory` tablo, indeks, trigger, constraint, VPD ve gelen FK sözlük satırlarını ayrıca saklar. Her bölümün kayıt sayısı ve her kaydın alanları yeniden karşılaştırılır. Eklenen, kaldırılan veya durum değiştiren envanter satırı `ODT_INVENTORY_CHANGED` hatası üretir. Tablo kapsamı ve FK sözlük bağlantıları açık BINARY collation kullanır. Böylece tırnaklı adların büyük-küçük harf farkı korunur. Alan karşılaştırmaları NULL dahil bayt eşitliğiyle yapılır.

Gelen FK için çağıranın doğruladığı aynı görünürlük kullanılır. Tam katalog istenmişse DBA görünümleri gerekir. Bu erişim sonradan yoksa ALL görünümlerine sessiz geçiş yapılmaz. Kısmi katalog tam görünürlük kanıtı sayılmaz. VPD sorgusu [Oracle ALL_POLICIES alanlarını](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_POLICIES.html) kullanır. Politika fonksiyonunun çağırdığı diğer kodun değişmediğini bu envanter tek başına kanıtlamaz. Etkin VPD için mevcut capability engeli ayrıca geçerlidir.

Her bölüm en fazla 10.000 kayıtla okunur. Toplam envanter de en fazla 10.000 kayıt olabilir. Alan başına 2048 Java karakteri ve üretilen blok için bir MiB sınırı uygulanır. Eksik tablo, görünmeyen sözlük, yinelenen satır veya sınır aşımı kontrol üretimini durdurur. Oturum, tablo veya yetkiler değiştirilmez.

Tek nesne tanımı ve envanter kontrolleri birlikte kullanılmalıdır. Constraint kontrol ifadesinin veya trigger gövdesinin ayrıntıları DDL tanımı üzerinden doğrulanır. Önceden ayrılmış ID eşlemeleri bu bileşenlerin kapsamında değildir.

## Onaylı plana bağlama

`SqlSchemaGuard.capture` bir `ExecutionPlan` alır. Yakalama öncesinde ve sonrasında canlı metadata, SQL istemcisi capability kuralları ve gelen referans kataloğu onaylı planla karşılaştırılır. Önizlemeden sonra değişmiş hedef kendiliğinden yeni onay sayılmaz. Hedef tablolar, bilinen indeks ve trigger tanımları ile envanterler birlikte yakalanır.

Ara incelemede CHECK kuralının onay ile yakalama arasında değişmesi için bir boşluk bulundu ve hedefli testle düzeltildi. TableMetadata artık checkConstraintsHash alanıyla C türü kuralların tam koşullarını ve durumlarını onaylı özete bağlar. Anahtar ve ilişki constraint listesi P, U ve R olarak korunur. CHECK ekleme, silme, durum veya aynı isimli koşul değişimi yeni yakalama sırasında eski onayla kabul edilmez.

Koşul, kesilebilen SEARCH_CONDITION_VC yerine tam SEARCH_CONDITION LONG akışından okunur. Sorguda LONG son kolondur. Önce ad, status, validated, deferrable, deferred, rely, invalid, bad, generated ve view_related alanları okunur. Sonra aynı kaydın tam koşulu alınır. NULL veya boş koşul, 10.000 kayıt, tek koşulda bir Mi UTF-16 birimi veya tablo toplamında dört Mi UTF-16 birimi sınır aşımı keşfi durdurur. Owner ve tablo kapsamı ile ad sırası açık BINARY kullanır. SHA-256 her alanın NULL işaretini veya UTF-8 bayt uzunluğunu, sürümü, tablo kimliğini ve kayıt sayısını içerir. Metadata açık koşul yerine yalnız özeti saklar.

Alanların ve LONG ile kesilebilen VC farkının resmi kaynağı [Oracle ALL_CONSTRAINTS belgesidir](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_CONSTRAINTS.html). Düzeltme sonrası dört onay boşluğu testi ve 4.000 karakterden uzun koşulun sonundaki değişiklik testi geçti. Güncel geniş regresyon ayrıca izlenir. Eski geliştirme sürümünde checkConstraintsHash alanı olmadan üretilmiş paket, önizleme ve planlar tekrar hazırlanmalıdır. Eksik alan kendiliğinden boş CHECK kümesi olarak onaylanmaz.

`writeTo` önce gerçek SQL oturumunun veritabanı, PDB, servis, kullanıcı ve schema kimliklerini karşılaştıran bloğu yazar. Ardından envanter, gerektiğinde başka owner tablosunun görünür yetkileri, nesne tanımları ve sequence kontrolleri ayrı sınırlı bloklar halinde yazılır. Bütün betik tek büyük String içinde biriktirilmez. Writer hatasında kısmi dosya tamamlanmış kontrol sayılmaz. Dosyanın özel erişimi ve tamamlanınca yayımlanması operatör katmanında sağlanmalıdır.

Metadata kontrolleri ayrı anonim autonomous transaction bloklarıdır. Yalnız sözlük ve metadata okurlar. Her blok kendi transaction'ını rollback ile bitirir. Ana iş transaction'ına commit veya rollback gönderilmez. Bu ayrım gereklidir çünkü SERIALIZABLE ana transaction içindeki normal sözlük sorgusu daha eski ayarı görebilir. Gerçek istemci testi, sequence değişikliğinin ilk uygulamada kaçırıldığını gösterdi. Oracle'ın [autonomous transaction belgesi](https://docs.oracle.com/en/database/oracle/oracle-database/19/lnpls/autonomous-transactions.html) bu bağımsızlığı açıklar. Yeni tablo veya kalıcı procedure kurulmaz.

`SqlSequenceGuard` MIN_VALUE, MAX_VALUE, INCREMENT_BY, CACHE_SIZE, CYCLE_FLAG, ORDER_FLAG, SCALE_FLAG, SHARDED_FLAG ve SESSION_FLAG alanlarını kontrol eder. NEXTVAL veya CURRVAL çağırmaz. LAST_NUMBER karşılaştırılmaz. Başka işlemlerin sequence tüketmesi eski onayı tek başına bozmaz. Üretim ayarı değişikliği `ODT_SEQUENCE_CHANGED` hatası verir. Kontrol, ID tahsisi veya sabit eşlemenin kalıcı saklanması yerine geçmez.

Başka owner tablosunda görünür tablo yetkileri, etkin roller, PUBLIC ve okuyucunun kullandığı ANY yetkileri aynı oturumda yeniden değerlendirilir. Beklenen yetki kümesi farklıysa `ODT_PRIVILEGES_CHANGED` hatası verilir. Bu kontrol yeni bir yetki kazandırmaz. Yetkilerin iş nesnesine yeterli olduğu capability ve Oracle DML denetimleriyle ayrıca doğrulanır.

Tam betik, gerçek hedef kimliği ve güncel metadata kontrolünden sonra ön görüntüleri kilitleyip karşılaştırmalı, sabit ID ve FK eşlemesini kullanmalı ve bütün son görüntüleri doğrulamalıdır. Beklenmedik audit üretimi bu kontrollerden çıkarılarak sessizce kabul edilemez. Betik üretiminde eşlemeler kalıcı yazılmalı ve aynı plan için yeni ID ayrılması engellenmelidir.

StandaloneSqlRenderer bu kontrolleri sabit ScriptArtifact DML'iyle birleştirir. Ön görüntüler ilk yazımdan önce kilitlenir. Bilinen kolonlar beklenen değerle karşılaştırılır. Açık üretim izni olan audit alanları ilk sonuçta kabul edilse de bütün gerçek sonuçlar SqlPostimageGuard üzerinden son kontrolde sabit kalmalıdır. Betik COMMIT veya başarılı EXIT üretmez. Kaynak paketin aynı kaldığı üretim sonunda tekrar doğrulanır.

Açık dosya erişimi, açık operatör seçimi, saklama politikası ve elle çalıştırmanın günlük sınırları [operatör rehberinde](operator-guide.md) açıklanır. Mevcut ScriptArtifact parçalarını doğrudan birleştirmek bu gereksinimleri karşılamaz. Yeni üretici Java yürütücüsündeki gerekli veri kontrollerini SQL bloklarıyla taşır. Gözetimli günlük ve commit yanıtı ise elle çalıştırmada gözlenmiş sayılmaz.

## Doğrulama

`SqlImageGuardIT` ve `SqlObjectGuardIT` gerçek Oracle anonim blokları çalıştırır. Fixture DDL işlemleri yalnız testin kendi rastgele ODT_TEST_ nesnelerine aittir. Ürün kontrolü DDL yapmaz. `SqlClientImageGuardIT` ve `SqlClientObjectGuardIT` aynı blokları gerçek SQLPlus ve SQLcl süreçlerinde sınar. Genel son kabul ve güncel koşum sonuçları [ilerleme kaydında](../implementation-progress.md) izlenir.

`SqlTableInventoryIT` yeni indeks ve trigger, trigger durum değişimi, yeni profil dışı FK ve aynı isimli birleşik FK'nin kolon sırası değişimini sınar. Büyük-küçük harfi farklı tırnaklı tablolar, dilsel NLS oturumunda ayrı kalmalıdır. `SqlClientTableInventoryIT` NLS kapsamını ve yeni trigger reddini iki gerçek istemcide kontrol eder. Test ortamındaki VPD listesi boştur. Gerçek politika ekleme veya değiştirme kabulü bu testlerle yapılmış sayılmaz.

Bu testler bağımsız betiğin tamamlandığını veya son dağıtımın bu bileşenleri içerdiğini kanıtlamaz. Son artifact üzerinde bütün operatör akışı ayrıca çalıştırılacaktır.
