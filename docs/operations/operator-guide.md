# Oracle Data Transfer operatör akışı

Author: Mehmet KARACAN
Date: 2026-11-14

Bu belge geliştirilen komut satırının mevcut durumunu açıklar. inspect, export, verify, review-triggers, preview, decide, JDBC ve SQL istemcisiyle apply, render-sql, önizleme ve çalışma raporu, reconcile ve cleanup komutları bağlandı. Bağımsız SQL çıktısının geniş kabulü sürmektedir. Java dahil Windows x64 geliştirme paketi üretildi. Bu belge sürüm adayı kabulü değildir.

## Operatör ayarı

[Örnek operatör ayarı](../../examples/operator.example.json) kaynak ve hedef bağlantısını, anahtar deposu dosyalarını ve çalışma klasörünü tanımlar. Örnekteki adres ve kullanıcılar yer tutucudur. JSON dosyasında parola alanı bulunmaz. Bilinmeyen alan, yinelenen alan, yanlış sürüm, tür dönüştürme, geçersiz UTF-8 ve bir MiB üstü dosya reddedilir.

Göreli workspace ve anahtar deposu yolları ayar dosyasının bulunduğu klasöre göre çözülür. Windows yolları JSON kaçış kuralıyla yazılır veya ileri eğik çizgi kullanılır. Dosya yolu alanına file URI yazılmaz. Ayarı okumak klasör oluşturmaz ve bağlantı açmaz.

credentialRef ve passwordRef gizli değerlerin kendisi değildir. secretEnvironment boşsa gerekli değer gizli konsol girişinden istenir. Gizli konsol yoksa komut hata verir. Otomasyon için secretEnvironment alanında bir referans açıkça bir ortam değişkeni adına bağlanabilir. Ortam değişkeninin değeri JSON dosyasına yazılmaz. Eşlenen değişken eksikse başka bir sır kaynağına otomatik geçilmez. Ürün geliştirmedeki .local/credentials.env dosyasını kendiliğinden okumaz.

Paket ve operatör anahtarlarının rolleri [anahtar yönetimi rehberinde](key-management.md) açıklanır. Paket imzalayıcı anahtarı ile alıcı anahtarı farklı olmalıdır. Anahtar deposu parolası bağlantı parolasından ayrıdır. Her komut açtığı anahtar deposunu kapatır ve kullandığı parola dizisini temizler. JVM veya işletim sistemi belleğinin tamamen silindiği garantisi verilmez.

## Mevcut komutlar

Taşınabilir Windows paketinde komutlar odt.cmd üzerinden çalıştırılır. Kurulu Java gerekmez. [Dağıtım rehberi](portable-distribution.md) üretim ve ayrı süreç testlerini açıklar. Kaynak koddan geliştirme çalıştırmasında giriş sınıfı datatransfer.cli.Main olur ve Java 21 ile uygulama bağımlılıkları classpath içinde bulunmalıdır.

| Komut | Zorunlu seçenekler | Sonuç |
| --- | --- | --- |
| inspect | --config, --profile, --side source veya target | Canlı tablo, kolon ve constraint bilgisi ile uyumluluk engelleri |
| export | --config, --profile, --output | Seçilen kayıtları ve profilin izin verdiği ilişkileri içeren şifreli paket |
| verify | --config, --package | Veritabanına bağlanmadan bütün paket ve imza kontrolü |
| review-triggers | --config, --package | Paketin hedef tablolarındaki trigger tanımlarını açık metin olarak inceleme ve boş onay şablonu |
| preview | --config, --package, --output | Canlı hedef karşılaştırmasını özgün SCN ile şifreli operatör belgesine kaydetme |
| report | --config, --preview | Şifreli önizlemenin maskeli kayıt ve aday listesini veritabanına bağlanmadan gösterme |
| decide | --config, --package, --preview, --choices, --output | Açık seçimleri karar motoruyla doğrulayıp şifreli plan oluşturma |
| decide | --config, --package, --preview, --interactive true, --revision, --output | Gerçek konsolda seçimleri düzenleyip somut planı onaylama |
| apply | --config, --package, --plan, --confirm-plan | Somut plan özetini doğrulayıp yeni JDBC oturumunda uygulama |
| apply | Yukarıdaki seçeneklere ek --mode sqlplus veya sqlcl, --client | Seçilen gerçek SQL istemcisinde sınırlı skaler kapsamı aynı günlük ve onay kurallarıyla uygulama |
| render-sql | --config, --package, --plan, --confirm-plan, --allow-plaintext true | Sabit ID eşlemelerini şifreli günlüğe kaydedip özel çalışma klasöründe açık transfer.sql üretme |
| report | --config, --journal | Şifreli çalışma günlüğünü veritabanına bağlanmadan doğrulayıp durum ve sayıları gösterme |
| reconcile | --config, --journal | Günlükteki gerçek eşlemeleri mevcut hedefle salt okunur karşılaştırma |
| cleanup | --config, --runs | Seçilen terminal çalışmaların silme listesini ve onay özetini gösterme |
| cleanup | Yukarıdaki seçeneklere ek --confirm-cleanup | Aynı somut temizlik planını yeniden doğrulayıp seçilmiş günlükleri silme |

--help ayar veya sır istemeden mevcut komutları gösterir. Bilinmeyen, yinelenen veya eksik seçenekler reddedilir. Parola komut argümanı olarak kabul edilmez.

inspect iş kayıtlarını, seçim filtrelerini, varsayılan SQL ifadelerini veya trigger gövdelerini rapora koymaz. Nesne adlarını ve gerçek bağlantı kimliğini gösterir. Uyumluluk engeli varsa raporla birlikte çıkış kodu 2 verir. export mevcut çıktı dosyasının üzerine yazmaz. verify alıcı özel anahtarını ve yerel güvenilir gönderen kaydını kullanır, veritabanı parolasını istemez.

preview paket anahtarları ile operatör anahtarlarının gerçek RSA anahtarlarını karşılaştırır. Aynı anahtarın farklı dosya veya ad altında tekrar kullanılması reddedilir. Önizleme bütün hedef kayıtlarını karşılaştırdıktan sonra operatör anahtarlarıyla imzalanır ve şifrelenir. Etkin trigger varsa aşağıdaki inceleme ve açık onay gerekir.

report kayıt numarası, eşleşme durumu, aday numarası, tablo, anahtar kolon adları ve değişen kolon adlarını gösterir. Anahtar değerleri ve ön görüntüler çıktıya gelmez. Aynı hedef farklı kurallarla bulunmuşsa tek aday numarası alır. Numara ve sıra gösterilen previewHash ile birlikte anlamlıdır. Hedef sonradan değişse bile rapor yeni önizleme üretmez, kaydedilmiş SCN ve hash değerini korur. Karar ve uygulama bu eski görüntüye bağlanacak, canlı hedef değişikliği yazım öncesinde ayrıca kontrol edilecektir.

## Trigger incelemesi ve açık onay

review-triggers önce paketi doğrular, sonra hedef metadata ve trigger kaynaklarını salt okunur inceler. Hedef bağlantısı ve paket anahtarı gerekir. Operatör anahtarı, ID tahsisi ve çalışma klasörü gerekmez. Komut açık kod gösterme talebidir. Çıktıdaki body ve definition alanları trigger kodunda yazılı sabitleri de içerebilir. Bu çıktıyı ortak log veya paylaşım klasörüne yönlendirmeyin. Diğer raporlar trigger kodunu göstermez.

Her trigger için tablo, owner, name, type, event, enabled, bodyVisible, bodyHash, writtenColumns, body ve definition gösterilir. definition koşullar ve FOLLOWS gibi sıra beyanları dahil ALL_SOURCE içindeki tam kaynak metnidir. bodyHash alan adı korunmuştur ancak özet yalnız gövdeyi kapsamaz. Sürümlü ve uzunlukla çerçevelenmiş özet tablo bağı, trigger kimliği, türü, olayı, gövdesi ve tam kaynak tanımına bağlıdır. Kaynak görünmüyorsa onaylanabilir bir özet üretilmez. Bu görünürlük yetkisi bütün ortamlarda varsayılmaz.

İncelemede çağrılan prosedürleri, paketleri, autonomous transaction kullanımını ve dış sistem etkilerini ayrıca değerlendirin. Araç çağrılan kodun bağımlılık ağacını incelemez veya onaylamaz. Trigger onayı bağımsız yan etkilerin rollback ile geri alınacağını garanti etmez. Çağrılan kod değişirse trigger tanımı aynı kalabilir. Bu kodların değişiklik yönetimi operatörün inceleme sorumluluğundadır.

Çıktının approvalTemplate nesnesini ayrı UTF-8 JSON dosyasına alın. formatVersion, packageHash ve metadataHash değerlerini koruyun. approvedTriggerHashes başlangıçta boştur. Yalnız incelediğiniz etkin trigger'ların bodyHash değerlerini bu diziye ekleyin. Bütün raporu onay dosyası olarak vermeyin. preview komutuna `--approved-triggers FILE` ekleyin. Dosya bir MiB ile sınırlıdır. Fazladan alan, eksik alan, yinelenen alan veya hash, tür dönüştürme, ilgisiz hash, yanlış paket ve değişmiş hedef metadata reddedilir. Gerekli bir etkin trigger'ın onayı eksikse önizleme oluşmaz. Görünmeyen kaynak ve diğer profil uyumluluk engelleri bu dosyayla aşılamaz.

Onay dosyası operatör girdisidir, ayrı imzalı bir yetkilendirme belgesi değildir. Kabul edilen onaylar imzalı ve şifreli önizlemeye, karar planına ve plan özetine bağlanır. apply ayrıca planHash onayı ister ve canlı metadata değişikliğini yazım öncesinde denetler. Eski onay dosyasını yeni paket veya değişmiş tanımla tekrar kullanmayın. Yeniden inceleme ve önizleme gerekir. Önceki gövde özetiyle oluşturulmuş trigger içeren planlar da yeniden hazırlanmalıdır.

İnceleme en fazla 1024 trigger ve toplam dört Mi karakter açık kodla sınırlıdır. Tek gövde ve tek kaynak tanımı ayrı ayrı bir Mi karakteri aşamaz. Sınır aşılırsa kısmi rapor ve onay üretilmez. İnceleme sonunda metadata tekrar okunur. Bu kontrol DDL kilidi veya çağrılan kod için sürüm sabitlemesi sağlamaz.

Oracle sözlük alanları için [ALL_TRIGGERS](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_TRIGGERS.html) ve [ALL_SOURCE](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_SOURCE.html) belgeleri esas alınmıştır.

## Açık karar ve şifreli plan

decide komutu veritabanına bağlanmaz. İmzalı paketi ve şifreli önizlemeyi açar. Seçimleri aynı önizlemeye bağlar ve DecisionPlanner ile bütün kayıt ve ilişki kurallarını doğrular. Başarılı çıktı planHash, hedef kimliği ve eylem sayılarını içerir. Plan dosyası operatör anahtarlarıyla imzalanır ve şifrelenir. Mevcut çıktı dosyasının üzerine yazılmaz.

## Etkileşimli karar oturumu

Dosyadan seçim yerine `--interactive true --revision 1` kullanılabilir. revision pozitif karar sürümüdür. --choices ile birlikte kullanılamaz. Gerçek konsol bulunması gerekir. Yönlendirilmiş standart girdi üzerinden etkileşim taklidi yapılmaz. Konsol yoksa çıkış kodu 2 olur. Paket ve operatör anahtarlarına sahip oturum, doğrulanmış pakete ve kaydedilmiş önizlemeye bağlıdır. Bu adım hedefe bağlanmaz, ID ayırmaz ve iş verisini değiştirmez.

Oturum önce hedef kimliğini, SCN, önizleme özetini ve kayıt sayısını gösterir. Konsol mesajları satır bazında JSON olarak verilir. Başlangıçta hiçbir kayıt için karar seçilmez. Komutlar şunlardır:

| Konsol komutu | İşlem |
| --- | --- |
| list PAGE | Yirmi kayıtlık sayfayı maskeli gösterir. Sayfa ve kayıt numaraları 1 ile başlar |
| row ROW | Aday numaraları, değişen kolonlar, profil kolonları, tablo ilişkileri ve mevcut seçimi gösterir |
| choose ROW ACTION | INSERT_NEW, INSERT_PRESERVE, UPDATE, SKIP_REUSE veya SKIP_EXCLUDE seçer. Önceki seçim değiştirilebilir |
| clear ROW | Kaydın seçimini kaldırır |
| show ROW source | Paketteki tek kolonun açık değerini ayrıca onay isteyerek gösterir |
| show ROW candidate CANDIDATE | Kaydedilmiş hedef adayının tek kolonunu ayrıca onay isteyerek gösterir |
| finish | Bütün kararları ve ilişkileri doğrular, son özeti ve kayıt onayını sunar |
| quit | Dosya oluşturmadan iptal eder |
| help | Komutları tekrar gösterir |

UPDATE ve SKIP_REUSE seçiminde aday numarası ayrıca sorulur. UPDATE için kolonlar JSON dizi olarak yazılır, örneğin `["NOTE"]`. NULL ile üzerine yazılmasına izin verilen kolonlar ayrı JSON dizidir. İzin gerekmiyorsa `[]` girilir. Kaynakta NULL olan değerin hedefteki dolu değeri silmesi açık kolon izni olmadan kabul edilmez. Seçim mesajındaki planValidated false, satırın kaydedildiğini ancak bütün planın henüz doğrulanmadığını belirtir. PK güncellemesi, dışlanan parent'ın aktif child kaydı veya başka çözülmemiş koşul finish sırasında açıklamalı hata üretir. Seçimler düzeltilip finish yeniden çalıştırılabilir.

show kolon adını JSON dizesi olarak ister, örneğin `"NOTE"`. Sonra `SHOW ROW` biçiminde tam kayıt numarasıyla onay gerekir. Onay verilmeden değer yazılmaz. Yalnız profilde dahil edilmiş kolon gösterilir. Kaynakta maskeleme uygulanmışsa pakette özgün değer bulunmaz. Açık ayrıntı normal sonuç raporuna veya bir dosyaya eklenmez. Konsolun kullanıcı tarafından kaydedilmesi ya da ekran geçmişi uygulamanın denetiminde değildir. İşletim sistemi ve anahtar deposu erişimi operatörün yetki sınırıdır, ayrı bir uygulama kullanıcısı veya rol servisi yoktur.

Skaler ayrıntı en fazla 256 Unicode kod noktası gösterir ve devamı varsa truncated true olur. Kontrol karakterleri JSON kaçışlarıyla gösterilir. LOB için içerik açılmaz, tip, uzunluk ve özet gösterilir. Bu görünüm tam LOB dışa aktarımı değildir. Giriş satırları 4096 UTF-16 birimini aşamaz. Aşım veya kontrol karakteri oturumu doğrulama hatasıyla bitirir.

finish sonrasında hedef, eylem sayıları, ilişki sayısı ve anahtar değişimi olabilecek kayıt sayısı gösterilir. Gerçek ID tahsisi henüz yapılmaz. Şifreli planı kaydetmek için gösterilen planHash tam olarak yazılmalıdır. Yanlış onayda dosya oluşmaz ve düzenleme oturumu sürer. quit veya EOF iptali 0 kodu ve cancelled true ile bildirilir. Onaylanan planı uygulamak için ayrıca apply ve --confirm-plan gerekir. Konsol onayı veritabanı yazım onayı sayılmaz.

## Dosyadan karar seçimi

--choices dosyası UTF-8 NDJSON olur. İlk satır formatVersion değeri 1, report çıktısındaki gerçek previewHash ve pozitif revision değerini taşır. Sonraki her satır bir kayıt için rowNumber, action, candidateNumber, updateColumns ve nullOverwriteColumns alanlarını içerir. Son satır dahil her satır satır sonuyla bitmelidir. Başlık veya seçim satırında ek alan kabul edilmez.

Her kayıt için açık karar gerekir. rowNumber ve candidateNumber birden başlar ve aynı previewHash ile alınan report sırasına aittir. UPDATE ve SKIP_REUSE için aday numarası zorunludur. INSERT_NEW, INSERT_PRESERVE ve SKIP_EXCLUDE için candidateNumber null olmalıdır. UPDATE kolon listesi boş olamaz. NULL yazma izni ayrıca nullOverwriteColumns listesine eklenir ve yalnız güncelleme listesindeki kolonları kapsar. Diğer eylemlerde iki kolon listesi de boş olmalıdır.

Seçim dosyası kaynak veya hedef anahtar değerlerini içermez. Kayıt numarası dışında seçim çıkarımı yapılmaz. Eksik kayıt, yinelenen kayıt, farklı önizleme, geçersiz aday ve kapalı alan sözleşmesine uymayan girdi reddedilir. Sözdizimi geçerli olsa da yanlış iş eşleşmesi, korunacak kolon güncellemesi veya çözülmemiş bağımlılık plan oluşturamaz. Yeni ID yalnız profilin desteklediği üretim yöntemiyle seçilebilir.

Planın içinde özgün önizleme ve tam DecisionSet ayrı uzunluklu iki bölüm olarak tutulur. Plan okuyucu bölüm sınırlarını, toplam boyutu, dosya sonunu ve ortak önizleme bağını kontrol eder. Bu okuma tek başına uygulama yetkisi değildir. apply aynı imzalı paketle ExecutionPlan nesnesini yeniden kurar ve canlı hedefi doğrular.

## Planı uygulama ve sonucu inceleme

apply için --confirm-plan değeri decide çıktısındaki gerçek planHash olmalıdır. Yanlış onay veya bozuk plan çalışma klasörü oluşturulmadan reddedilir. Başarılı doğrulama sonrasında yerel çalışma hakkı alınır. Bu kayıt aynı planın ikinci kez çalıştırılmasını engeller ve kapanışta silinmez. Başarısız çalışma da kendiliğinden tekrar denenmez.

workspace üst klasörü mevcut olmalıdır. Uygulama yeni kök ve alt klasörleri yalnız operatöre açık izinlerle oluşturur. İşaretsiz mevcut klasörü kullanmaz veya izinlerini değiştirmez. Junction ve sembolik bağlantılı yollar reddedilir. Klasör işaretleri ve özel izinler yeniden denetlenir. Bu kontroller aynı kullanıcı veya yönetici yetkisiyle eşzamanlı müdahaleye karşı işletim sistemi yalıtımı sağlamaz. Günlük workspace/runs/RUN_UUID/journal.odtj altında şifreli tutulur. claims klasörü kalıcı tekrar çalıştırma kayıtlarını içerir.

apply raporu runId, outcome, journalRecorded, failureCode ve cleanupComplete alanlarını verir. COMMITTED bilinen commit sonucudur. journalRecorded false ise son durum günlüğe yazılamamıştır. cleanupComplete false ise sonuç alındıktan sonra komutun sahip olduğu kaynaklar kapatılırken hata gözlenmiştir. Bu alanlar bilinen veritabanı sonucunu değiştirmez. COMMIT_UNKNOWN veya ROLLBACK_UNKNOWN için otomatik tekrar veya ters DML yapılmaz.

--mode verilmezse JDBC kullanılır. --mode jdbc açıkça da yazılabilir. SQL*Plus için --mode sqlplus, SQLcl için --mode sqlcl seçilir ve --client ile güvenilir yerel istemcinin çalıştırılabilir dosyası belirtilir. JDBC modunda --client kabul edilmez. İstemci türü, gerçek sürüm çıktısı ve çalıştırılabilir dosya özeti denetlenir. Dosya yolu bağlantı parolası içermez. SQL modunda da operatör uygulamasının JDBC bağlantısı metadata ve sequence tahsisi için gereklidir. Hedef sunucuya uygulama kurulmaz.

SQL istemcisi modu yalnız [desteklenen skaler kapsamı](sql-client-mode.md) kullanır. LOB, ekleme sonucunda üretilen anahtar ve desteklenmeyen döngüler otomatik olarak JDBC yoluna çevrilmez. Uyumsuz plan durur. Kalıcı çalışma hakkı alınmadan ID ayrılmaz. Bütün aktif kayıtların ID tahsisi tamamlanır ve değişmez eşlemeler hazırlanır. Native yürütücü ön görüntüleri, sabit eşlemeleri ve son görüntüleri günlükle bağlar, kontroller tamamlandığında tek oturumda commit gönderir. Ayrılan sequence değerleri sonraki hata veya rollback ile geri verilmez.

## Açık SQL dosyası

`render-sql --config operator.json --package selected.odtp --plan approved.odto --confirm-plan PLAN_HASH --allow-plaintext true` onaylı plandan bağımsız SQL dosyası üretir. PLAN_HASH yerine decide çıktısındaki tam planHash yazılır. Açık dosya izni zorunludur. Yanlış plan onayı ve true dışındaki izin değeri çalışma klasörü veya ID tahsisi başlamadan reddedilir. Bu komut iş DML'i veya commit çalıştırmaz. Sequence üzerinden ID ayırabilir ve bu değerler hata veya rollback ile geri verilmez.

Dosya yalnız özel workspace içindeki `runs/RUN_ID/transfer.sql` konumunda oluşur. Ayrı bir output konumu kabul edilmez. Her ID tahsisi ve bütün sabit FK eşlemeleri dosya yayımlanmadan önce şifreli günlüğe kalıcı yazılır. Aynı plan için render-sql veya apply tekrar çağrılamaz. Dosya üretimi hata alsa bile kalıcı çalışma hakkı kendiliğinden silinmez. Yeni ID üretip yeniden denemeyin.

Çıktı MANUAL_PENDING, commitConfirmed false, SQL dosyasının yolu, SHA-256 özeti, UTF-8 bayt sayısı ve günlük yolunu verir. Çıkış kodu 0 dosya üretiminin başarısıdır. Veritabanında aktarımın tamamlandığını göstermez. SQL dosyası bağlantı parolası veya özel anahtar içermez. Seçilmiş iş değerlerini açık ve geri çevrilebilir SQL ifadeleriyle içerir. UNISTR veya hex gösterimi şifreleme değildir.

Dosya önce özel klasörde kısmi adla yazılır. UTF-8 toplam boyutu en fazla bir GiB olur. Tam yazım diske zorlandıktan sonra aynı dosyaya hard link oluşturularak transfer.sql yayımlanır. Var olan veya aynı anda oluşturulmuş hedefin üzerine yazılmaz. Hard link desteklemeyen dosya sistemi hata verir. Kısmi üretim tamamlanmış SQL sayılmaz. Güç veya süreç kaybında kısmi dosya özel klasörde kalabilir. Komutun sonradan hata vermesi dosyanın yayımlanmadığını tek başına kanıtlamaz. Günlüğü ve çalışma klasörünü koruyup durumu inceleyin.

SQL dosyasını çalıştırmadan önce SHA-256 değerini komut raporundaki sqlSha256 ile karşılaştırın. Güvenilir SQLPlus veya SQLcl ile yeni ve başka iş yapılmamış bir oturum kullanın. Parolayı komut satırına yazmayın. SQLcl'yi geçmiş kapalı olacak şekilde `-nohistory -noupdates` seçenekleriyle başlatın. İstemci ve bağlantı için gözetimli akıştaki ağ şifrelemesi veya doğrulanmış TCPS koşullarını ayrıca sağlayın. Bağımsız dosya istemciyi başlatmadığı için bu bağlantı ayarlarını kurmaz. Dosya başındaki ayarları değiştirmeyin. SQLcl'de FEEDBACK OFF kullanmayın.

İstemciyi transfer.sql dosyasının bulunduğu özel çalışma klasöründen başlatın. Oturumda dosyayı `@transfer.sql` ile açın. SQLPlus 19.33 Windows testinde Türkçe karakter içeren tam @ dosya yolu istemciyi hata kodu 1 ile kapattı. Aynı istemci ASCII ve boşluk içeren tam yolları açtı. Dosyanın kendi klasöründen göreli çağrılması Türkçe ve boşluk içeren klasörde de iki istemcide doğrulandı. Dosya başka konuma kopyalanmadı. SQLPlus için NLS_LANG, AL32UTF8 istemci karakter kümesini kullanmalıdır. Kabul süreci bu değeri yalnız kendi alt sürecine verdi. Sistem genelinde kalıcı karakter kümesi değişikliği yapılmadı.

Bağımsız betik gerçek hedefi ve şemayı denetler, eski kayıtları kilitler ve beklenen görüntülerini karşılaştırır. Sabit ID ve FK değerleriyle yazar. İlk gerçek son görüntüler oturumda geçici özetlere alınır ve audit alanları dahil tekrar kontrol edilir. Şema kontrolleri güncel sözlüğü ayrı autonomous transaction içinde okur. Bu blokların rollback komutu yalnız metadata transaction'ına aittir. Ayrıntılar [SQL kontrol blokları belgesindedir](sql-guards.md).

Betik COMMIT veya başarılı EXIT göndermez. SQL ve işletim sistemi hatalarında rollback ile çıkış ister. SQLPlus SP2 veya istemci komut hatalarını WHENEVER SQLERROR bütünüyle kapsamaz. Her hatada durun ve sonucu doğrulayın. Bütün kontrollerden sonra `ODT_MANUAL_READY_PLAN_HASH` satırı görünür. İşlem hâlâ açık transaction içindedir. Sonucu ve plan özetini kontrol edip aynı oturumda açıkça COMMIT veya ROLLBACK seçin. Hazır satırını görmeden commit etmeyin. Normal çıkışta commit kapalı tutulur.

Elle yürütmenin gerçek satır sonuçları ve commit yanıtı uygulama tarafından gözlenmez. Günlük bu nedenle APPLYING aşamasında kalır. BeforeImage, RowResult, READY_TO_COMMIT veya terminal başarı olayı uydurulmaz. report çıkış kodu 4 verir. reconcile mevcut son durumu tam commit kanıtı saymaz ve sonuç görüntüleri eksik olduğu için AMBIGUOUS olabilir. cleanup bu çalışmayı silmez. Elle sonuç, operasyon ve DBA kontrolüyle ayrıca kayıt altına alınmalıdır. Bu sınırlar istenmiyorsa gözetimli apply yolunu kullanın.

Açık SQL dosyasını erişimi geniş bir klasöre, genel paylaşıma veya kaynak depoya kopyalamayın. Kurumun hassas veri saklama süresi boyunca özel erişimi koruyun. Günlük, sabit eşlemeler ve tekrar uygulama hakkı kaydı korunmadan dosyayı yeniden üretmeyin. Diskteki dosyayı silmek güvenli fiziksel silme garantisi değildir. Workspace anahtar ve belirsiz çalışma temizliğinin kapsamı ayrıca aşağıda açıklanır.

report --journal operatör anahtarlarını kullanarak günlüğün tamamını doğrular. Durumu, hedefi, plan özetini ve karar ile eşleme sayılarını gösterir. Veritabanı parolasına ihtiyaç duymaz. Eksik veya bozulmuş günlük geçerli bölümüne kadar raporlanmaz. PREVIEWED veya APPLYING gibi sonlanmamış durumlar tamamlanmış işlem sayılmaz.

reconcile önce günlüğü doğrular, sonra hedefi tek SCN üzerinden salt okunur karşılaştırır. OBSERVED_BEFORE, OBSERVED_AFTER veya AMBIGUOUS gözlemini gösterir. Anahtar ve kayıt değerleri çıktıya eklenmez. Gözlem commit geçmişini kanıtlamaz, günlüğü değiştirmez ve yeniden uygulama izni vermez. Sonlanmamış günlük veya belirsiz karşılaştırma çıkış kodu 4 üretir.

Günlük eksilirse claim dosyasını silerek veya başka workspace seçerek yeniden başlatmayın. Günlük, claim ve operatör anahtarlarını birlikte koruyup hedefi inceleyin. Yalnız günlük kaybında korunan claim aynı planı engeller. Workspace ve claim birlikte kaybolursa bu yerel kayıt ikinci uygulamayı önleyemez. Fiziksel süreç kesintisi ve günlük kaybı kabulünün sınırları [dağıtım rehberindedir](portable-distribution.md).

Normal çıktı tek JSON raporudur. İş kaydı değerleri, bağlantı parolası ve özel anahtar bu rapora eklenmez. review-triggers açık kod içeren özel inceleme komutudur. Hata çıktısı ham istisna veya argüman içermez. Başarı 0, doğrulama engeli 2, işlem hatası veya doğrulanmış rollback 3, belirsiz uygulama veya kurtarma incelemesi 4 olur.

## Seçilmiş günlükleri temizleme

cleanup --runs değeri virgülle ayrılmış en fazla yüz farklı çalışma UUID değeridir. İlk çağrıda --confirm-cleanup verilmez. Komut hiçbir dosyayı silmeden çalışma kimliği, terminal durum, şifreli günlük boyutu ve cleanupHash gösterir. Aynı listeyle tekrar çağrılırken --confirm-cleanup alanına bu gerçek özet yazılır. Seçim sırası özeti değiştirmez. Günlük içeriği, klasör işareti veya çalışma kapsamı değişmişse eski onay geçerli olmaz.

Yalnız bütün şifreli günlüğü doğrulanmış COMMITTED ve ROLLED_BACK çalışmaları temizlenebilir. Eksik günlük, canlı günlük kilidi, PREVIEWED, DECIDED, APPLYING, READY_TO_COMMIT veya COMMIT_UNKNOWN durumları reddedilir. Klasörün UUID değeri günlükteki çalışma kimliğiyle aynı olmalıdır. Junction, sembolik bağlantı ve genişlemiş erişim izinleri reddedilir. Eksik çalışma kökü temizlik sırasında oluşturulmaz.

Çalışma klasöründe yalnız journal.odtj ve .odt-directory bulunmalıdır. Ek anahtar dosyası, alt klasör veya başka bir dosya varsa seçim durur. Onay sonrasında bütün seçim tekrar denetlenir. Sonra her çalışma için günlük, klasör işareti ve boş kalan UUID klasörü silinir. Özyinelemeli silme yapılmaz. claims, clients, anahtar depoları, dağıtım ve seçilmemiş çalışmalar temizliğe dahil edilmez. Günlük silinse bile aynı planın tekrar uygulanmasını engelleyen claim kalır.

Silme geri alınamaz. İşletim sistemi hatası dosyaların bir kısmı silindikten sonra oluşabilir. Bu durumda çıkış kodu 3, complete false, tamamen silinen removedRuns listesi ve kısmen silinmiş olabilecek interruptedRun raporlanır. Otomatik onarım veya yeniden silme denenmez. Temizlik veritabanına bağlanmaz ve hedef veriyi geri almaz.

## Doğrulama durumu

2026-11-14 hedefli Oracle koşumunda 210 birim testi ve iki canlı komut senaryosu geçti. Gerçek izole tablodaki iki kayıttan yalnız seçilen kayıt pakete alındı. Paket bağımsız okuyucuyla açılıp gerçek değer kontrol edildi. verify için veritabanı parolası sağlanmadı ve komut başarılı oldu. Bozuk paket reddedildi, mevcut dosya değişmedi ve kaynak kayıtlar korundu. Bunlar Java içinden gerçek komut yönlendiricisiyle yürütüldü. Ayrı işletim sistemi süreci ve kurulu Java olmadan çalışma kabulü henüz yapılmadı.

CREATE yetkisi olmayan ayrı hesap ve gerçek TCPS uç noktası DBA hazırlığını bekler. Bu iki koşul mevcut geliştirme testleriyle geçmiş sayılmaz. Güncel kapsam [uygulama ilerlemesinde](../implementation-progress.md) izlenir.

JDBC ve native özel TCPS güven deposu ayarı [güven deposu rehberinde](tcps-trust.md) ve [TCPS örneğinde](../../examples/operator-tcps.example.json) açıklanır. Kaynak ve hedef farklı güven kullanabilir. Ayar parola yerine sır referansı taşır. SQL*Plus ve SQLcl için aynı sertifikalardan özel istemci klasöründe wallet üretilir. Eksik depo native apply başlamadan reddedilir. Yerel TLS testi gerçek Oracle TCPS kabulü sayılmaz. [DBA hazırlık listesi](dba-acceptance-prerequisites.md) dış ortam kabulünün ihtiyaçlarını belirtir.

Şifreli preview ve report bağlandıktan sonraki hedefli koşumda 218 birim ve dört canlı komut testi geçti. Önizleme alındıktan sonra hedef başka işlemle değiştirildi. Yalnız anahtar parolası verilen report komutu özgün SCN ve önizleme özetini korudu. Paket anahtarları operatör anahtarı olarak tekrar verildiğinde bağlantı ve çıktı oluşmadan reddedildi. Bozulmuş önizleme raporlanmadı. Bu kanıt karar veya uygulama komutunun kabulü değildir.

decide eklendikten sonraki hedefli koşumda 222 birim ve beş canlı komut testi geçti. Şifreli plan bağımsız olarak açılıp aynı paketle yeniden kuruldu ve aynı planHash elde edildi. Veritabanı parolası verilmeden karar komutu tamamlandı. Eksik karar, başka önizleme özeti, PK güncellemesi ve PRESERVE profiliyle INSERT_NEW seçimi çıktı oluşturmadan reddedildi. Bu test uygulama veya commit yapmaz.

JDBC apply ilk bağlandığında 227 birim ve altı canlı komut testi geçti. Kaynak ve hedef için ayrı izole tablolar kullanıldı. Güncelleme commit edildi ve şifreli günlük bağımsız okuyucuyla doğrulandı. Yanlış onay ve bozuk plan klasör oluşturmadan reddedildi. Aynı plan tekrar çalıştırılmadı ve kaynak kayıtlar korundu. Hedefin sonradan değişmesi, çalışma raporu ve reconcile komutlarının genişletilmiş doğrulaması devam etmektedir.

Günlük raporu ve reconcile bağlandıktan sonra 227 birim ve altı genişletilmiş canlı komut testi geçti. Günlük veritabanı bağlantısı olmadan raporlandı. Hedefin son görüntüsü doğrulandı, dışarıdan değişen değer belirsiz gözlem olarak bildirildi. Önizlemeden sonra başka işlemle değişen kayıt apply sırasında reddedildi ve rollback sonrasında diğer işlemin değeri korundu. Bozulmuş günlük hedef bağlantısından önce reddedildi. Fiziksel bağlantı kesintisi ve bütün ürünün son kabulü bu koşumun kapsamı değildir.

SQL istemcisi apply bağlantısından sonra 227 birim ve iki canlı native komut testi geçti. SQL*Plus 19.33 ve SQLcl 26.2 için ayrı fixture kullanıldı. Yalnız parent seçimi ve adlandırılmış ilişki yolu ile üç parent ve üç child pakete alındı. Yeni ID, SKIP_REUSE ve UPDATE kararları komut üzerinden şifreli plana dönüştürüldü. Native commit sonrasında altı sabit eşleme ve altı sonuç kaydı bağımsız günlük okuyucusuyla doğrulandı. Bileşik child anahtarları doğru hedef parent ID'lerine bağlandı. Mevcut hedef child korundu ve tekrar uygulama girişimi yeni sequence değeri tüketmeden engellendi.

cleanup eklendikten sonra 233 birim ve altı canlı komut testi geçti. Yanlış onay ve önizleme günlük dosyasını korudu. Doğru onay yalnız seçilen terminal çalışma klasörünü sildi. Anahtar deposu ve diğer günlük korundu, aynı plan kalıcı claim nedeniyle yeniden çalıştırılamadı. Temizlik komutuna veritabanı parolası verilmedi. Dosya testlerinde belirsiz durumlar, açık günlük kilidi, başka UUID altına taşınmış günlük, ek anahtar dosyası ve onay sonrası junction değişimi reddedildi.

review-triggers ve --approved-triggers eklendikten sonra tam Oracle koşumu 233 birim ve 194 canlı testle geçti. Açık inceleme, boş şablon, eksik ve ilgisiz onay, eski paket veya metadata özeti ve bozuk JSON senaryoları sınandı. Trigger değişikliği eski planla yazımı engelledi. Yeni onayla INSERT_PRESERVE commit edildi ve hedef kayıt bağımsız SELECT ile doğrulandı. WHEN ve FOLLOWS değişikliklerinin gövde aynı kalsa da özeti değiştirdiği ayrıca gösterildi. Bu yeni komutun ayrı süreç dağıtım testi henüz çalıştırılmadı.

Etkileşimli decide sonrasında 233 birim ve dokuz canlı komut senaryosu geçti. 46 kayıtla sayfalama, beş eylem, seçim değiştirme, eksik NULL izni, dışlanan parent, yanlış son onay, iptal ve uzun giriş denetlendi. Uzun Unicode değerinin gösterimi sınırlanırken hedefe tam değerin yazıldığı doğrulandı. Yeni parent ID ve child bağlantısı bağımsız SELECT ile kontrol edildi. Üçüncü geliştirme ZIP'inde gerçek konsoldan onay ve iptal de geçti. Türkçe ve emoji görünümü, konsol kod sayfasının geri yüklenmesi, onaylı planın bağımsız okunması ve bu adımın hedefe yazmaması doğrulandı.
