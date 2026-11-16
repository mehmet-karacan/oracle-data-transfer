# Oracle Data Transfer geliştirme planı kanıt denetimi

Author: Mehmet KARACAN
Date: 2026-11-16

Bu belge [geliştirme planındaki](../plans/oracle-secili-veri-aktarimi-gelistirme-plani.md) 55 kontrolün mevcut kanıtını eşler. İşlevin çalışması ile geçmişte bir testin önce başarısız çalıştırıldığının kaydı ayrı değerlendirilir. Tutulmayan geçmiş kayıt geriye dönük üretilmez. Bu denetim bütün ürünün son kabulü değildir.

Kontrol numarasındaki ilk sayı plandaki görev, ikinci sayı o görevin kontrol sırasıdır. Bazı test adları uygulamada daha açıklayıcı veya birleşik adlara dönüşmüştür. Eşleme dosya adı benzerliğine değil assertion kapsamına dayanır. SQL fixture dosyası yerine kendi rastgele nesnelerini yöneten OracleTestFixture kullanılmıştır. İlişki dolaşımı SelectionPlanner içinde uygulanmıştır.

## Güncel ana kanıtlar

- Standart verify 238 birim testiyle 05:50 tarihinde geçti. Kayıt .local/operator-wire-base-verification.log dosyasıdır.
- Tam JDBC Oracle koşumu 238 birim ve 212 canlı testle 05:05 tarihinde geçti. Kayıt .local/operator-physical-cut-oracle-regression.log dosyasıdır.
- Tam SQL istemcisi koşumu 238 birim ve 110 canlı testle 04:47 tarihinde geçti. Kayıt .local/operator-check-binding-native-regression.log dosyasıdır.
- Paket 5 aynı artifact üzerinde 22 birleşik senaryo ve ayrıca gerçek konsolda onay/iptal testlerini geçti. Sonradan eklenen iki gerçek TCP commit yanıtı senaryosu da paket 5 uygulamasında geçti. Kayıtlar .local/portable-5-full-acceptance.log ve .local/portable-wire-commit-response.log dosyalarıdır.
- Bu kanıtlar toplanırken üretim Java dosyaları [bağımsız inceleme](../reviews/2026-11-16-independent-review.md) envanterindeki aynı 192 dosyaydı. Sonradan eklenecek üretim değişikliği için bu sonuçlar kendiliğinden geçerli sayılmaz.

## Görev 1 ile 5

| Kontrol | Durum | Doğrudan kanıt ve sınır |
| --- | --- | --- |
| 1.1 | Doğrulandı | pom.xml sürümleri, Maven Wrapper, doğrulanmış Temurin arşivi, uyumluluk kaydı, paket envanteri ve runtime lisans testleri |
| 1.2 | Geçmiş kanıt eksik | ProfileLoaderTest.rejectsRawSql, ProfileValidatorTest anahtar, sürüm ve limit testleri mevcut ve geçiyor. İlk geliştirmedeki başarısız koşum kaydı bu denetimde bulunmadı |
| 1.3 | Doğrulandı | ProfileLoader, ProfileValidator, FilterOperator ve tipli KeyTuple uygulandı. Kapalı JSON, bind filtresi ve sürüm reddi sınandı |
| 1.4 | Doğrulandı | Güncel tam birim koşumu ProfileValidatorTest içindeki 21 testi çalıştırdı. 100001 kayıt ve 1073741825 açılmış bayt reddi assertion ile denetlenir |
| 1.5 | Doğrulandı | Proje temeli ve kaynak açıklamaları 7f1fb45, d51cf2b ve 5b06f9b commitlerinde bulunur. İlk aşama commitleri sonradan istenen Türkçe ASCII mesaj kuralından önceki tarihsel kayıtlardır |
| 2.1 | Kısmi | Birleşik FK, unique sırası, tırnaklı ad, identity, trigger, eksik metadata ve desteklenmeyen tip gerçek fixture'da sınanır. TABLE_NOT_VISIBLE testi olmayan nesne kullanır. Gerçek başka hesapla erişimi reddedilmiş nesne kabulü yoktur |
| 2.2 | Kısmi | OracleMetadataIT.discoversCompositeForeignKeyAndUniqueOrder, targetRequiresTriggerReviewAndDetectsFunctionBasedUniqueIndex ve rejectsUnsupportedActualTypeEvenWhenProfileClaimsBlob geçer. discoveryListsFixturesAndExecutesSelectOnly gerçek bağlantıyı SELECT ile sınırlar. Ayrı CREATE yetkisiz hesap yerine sayılmaz |
| 2.3 | Doğrulandı | OracleConnector, OracleMetadataReader, OracleCapabilities ve OracleSession mevcut. Sır referansı kullanılır. TCP şifreleme zorunludur. TCPS kimlik denetimini kapatan seçenek yoktur. Özel TLS güven deposu yapılandırması aşağıda ayrıca açıktır |
| 2.4 | Doğrulandı | Güncel tam Oracle koşumunda OracleMetadataIT 21 testle geçer. Test bağlantısı yokken skip üreten kabul yolu kullanılmaz |
| 2.5 | Doğrulandı | db7f842 metadata commit'i, uyumluluk ve yetki görünürlüğü belgeleri mevcut. Gerçek düşük yetkili hesap sonucu belgede açık tutulur |
| 3.1 | Doğrulandı | SelectionIT ve PortableOrderSelectionIT yalnız iki siparişi, ortak müşteri ve ürünü, seçili satırları doğrular. Aynı müşterinin diğer siparişi gelmez |
| 3.2 | Geçmiş kanıt eksik | Yol kapsamı, ortak parent tekilleştirme, tek SCN, UNDO hatası, skaler tip ve NULL/boş LOB testleri mevcut ve geçiyor. İlk başarısız koşum kaydı bu denetimde bulunmadı |
| 3.3 | Doğrulandı | SelectionPlanner, OracleSnapshotReader, PayloadEncoder ve LOB akışları mevcut. ConflictScannerIT.previewUsesMaskedPayloadAndComparesLobContentWithoutReferenceIds maskeli payload karşılaştırmasını doğrular |
| 3.4 | Doğrulandı | Tam Oracle koşumunda SelectionIT 13, OracleValueCodecIT 6 ve OracleLobCodecIT 3 testle geçti. LobCodecTest gerçek 64 MiB üretilmiş akışı ve bir bayt fazlası reddini sınar. Bu sınır kontrolü 64 MiB Oracle uygulama kapasitesi değildir |
| 3.5 | Doğrulandı | fe5874f ve edb8044 commitleri, selection ve payload-format belgeleri mevcut |
| 4.1 | Doğrulandı | JoseCodecTest yanlış alıcı, bilinmeyen imzalayıcı, yasak algoritma, ayrı AES/IV, boyut ve açma sınırlarını sınar. PackageSecurityTest ve FramedArchiveTest eksik, yinelenen, karışmış ve bozuk üyeleri reddeder. Kapsayıcı girişleri disk yolu taşımaz |
| 4.2 | Doğrulandı | JoseCodec kapalı JWE/JWS sözleşmesini uygular. Manifest açık boyutu 8 MiB, parça 4 MiB, toplam kapsayıcı üye sınırı 8192 olur. Kriptografik işlemler Nimbus ile yapılır |
| 4.3 | Doğrulandı | PackageVerifier bütün içerik doğrulanmadan VerifiedPackage döndürmez. PackageSecurityTest dosya içeriği değişip zaman damgası geri yüklense de sonraki okumayı reddeder |
| 4.4 | Doğrulandı | Güncel birim koşumunda PackageSecurityTest 7 testle geçti. Verifier veritabanı bağımlılığı taşımaz. PortableInputSafetyIT gerçek bağlantı sırlarıyla bozuk girdinin workspace ve DML öncesi reddini ayrıca doğrular |
| 4.5 | Doğrulandı | 840723f commit'i, key-management belgesi ve Pkcs12KeyProviderTest.rotationKeepsOldPackagesReadableUntilOldPrivateKeyIsRemoved mevcut |
| 5.1 | Doğrulandı | TargetSnapshotReaderIT aynı PK altında farklı iş kaydı, farklı unique adaylar, yeni ID ile gizlenemeyen çakışma ve gerçek Oracle karşılaştırmasını sınar. ConflictScannerIT iki kaynağın örtülü birleşmesini engeller |
| 5.2 | Doğrulandı | TargetSnapshotReader, MatchResolver, OracleValueCodec ve OracleTextRules PK, unique, iş anahtarı, tip dönüşümü ve karşılaştırma semantiğini uygular |
| 5.3 | Doğrulandı | PreviewHashes hedef, profil, paket ve metadata bağını kurar. ConflictConsole değer içermeyen rapor üretir. Ayrıntı yalnız açık konsol seçimiyle gösterilir |
| 5.4 | Doğrulandı | ConflictScannerIT.previewExecutesOnlySelectAndDoesNotAllocateSequenceValues gerçek bağlantıda sorgu türünü ve sequence tüketilmemesini doğrular. Sınıfın 8 testi tam Oracle koşumunda geçti |
| 5.5 | Doğrulandı | 6913623 commit'i ve conflict-preview belgesi mevcut. Yeni ID kararının operatör engeli PortableInputSafetyIT ile ayrıca geçti |

## Görev 6 ile 11

| Kontrol | Durum | Doğrudan kanıt ve sınır |
| --- | --- | --- |
| 6.1 | Doğrulandı | DecisionPlannerIT, DecisionBindingTest ve DependencyGraphTest doğrulanmış yeniden kullanım, dışlama, ortak parent, NULL izni ve referanslı anahtarı sınar |
| 6.2 | Doğrulandı | Beş karar ve bağımlılık denetimi DecisionPlanner ile DependencyValidator içindedir. PortableDecisionEffectsIT yeniden kullanım ve dışlamanın gerçek farklı sonuçlarını gösterir |
| 6.3 | Doğrulandı | ExecutionPlan, PlanKeyAnalysis ve PreviewHashes kolon seçimi ile paket, profil, hedef ve karar bağlarını uygular |
| 6.4 | Doğrulandı | DecisionPlannerIT 15 senaryoyla tam Oracle koşumunda geçer. DecisionCodecTest ve OperatorPlanTest bozuk karar, boyut ve değişmiş bağları reddeder |
| 6.5 | Doğrulandı | bd5dc11 commit'i ve decision-model belgesi mevcut |
| 7.1 | Doğrulandı | KeyMappingIT, GeneratedKeyIT, TargetGeneratedIT ve DependencyOrderIT gerçek ID, birleşik PK/FK, unique referansı ve döngü koşullarını sınar |
| 7.2 | Doğrulandı | KeyAllocator ve OracleInsertWriter tahsis ile gerçek RETURNING sonucunu ayırır. GeneratedKeyIT geçici LOB kaynaklarını gerçek başarı ve unique hatasında denetler |
| 7.3 | Doğrulandı | DependencyOrder ile ConstraintDeferral yalnız mevcut uygun FK'ları erteler. Gerçek döngü uygulaması ve IMMEDIATE doğrulaması sınanır |
| 7.4 | Doğrulandı | Tam Oracle koşumunda KeyMappingIT 12, GeneratedKeyIT 5 ve DependencyOrderIT 8 senaryoyla geçer |
| 7.5 | Doğrulandı | 692d622 commit'i, key-mapping belgesi ve immutable eşleme testleri mevcut |
| 8.1 | Doğrulandı | ApplyEngineIT değişmiş hedef, gerçek unique yarışı, yanlış satır sayısı, günlük hatası, caller transaction ve son bütün plan denetimini sınar |
| 8.2 | Doğrulandı | LocalRunGuard, EncryptedRunJournal ve JournalPlanWriter kalıcı bağ, karar ve tahsis sırasını uygular |
| 8.3 | Doğrulandı | ApplyEngine tek SERIALIZABLE transaction ve deterministik kilit kullanır. Oracle hata 8177 ve 1 için otomatik tekrar yoktur. Hacim kabulünün başarısızlığı ayrı tutulur |
| 8.4 | Doğrulandı | READY_TO_COMMIT gerçek görüntülerden sonra kalıcı yazılır. Trigger onaysızlığı ve terminal günlük yazım kaybı ayrı testlerle sınanır |
| 8.5 | Doğrulandı | ea74caa commit'i ve işlem belgeleri mevcut. Güncel ApplyEngineIT 19 senaryoyla tam Oracle koşumunda geçti |
| 9.1 | Doğrulandı | ApplyEngineIT ve RunRecoveryTest kesinti aşamalarını sınar. PortableProcessCutIT gerçek süreç sonlandırır. PortableCommitResponseIT gerçek ağ üzerinden commit yanıtını kaybettirir |
| 9.2 | Doğrulandı | RunRecoveryTest, LocalRunGuardTest ve RecoveryIT belirsiz durum, eski claim, rollback sonrası yeni plan ve gözlem sınırlarını denetler |
| 9.3 | Doğrulandı | RunRecovery ile Reconciler yeni ID üretmeden salt okunur uzlaştırır. PortableProcessCutIT günlük kaybında korunan claim engelini sınar. Bütün workspace kaybı için tek uygulama güvencesi verilmez |
| 9.4 | Doğrulandı | RecoveryIT 10 senaryoyla tam Oracle koşumunda geçti. Gerçek commit yanıtı ağ kaybı ayrıca iki kontrollü senaryoyla geçti |
| 9.5 | Doğrulandı | 34be704 commit'i, recovery ve journal-format belgeleri mevcut. Commit sonrası ters DML otomatik uygulanmaz |
| 10.1 | Doğrulandı | SqlClientCapabilitiesIT, SqlClientIT ve OracleSqlLiteralIT LOB, üretilen anahtar, döngü, literal ve istemci hata yollarını sınar |
| 10.2 | Doğrulandı | OracleSqlLiteral, ScriptArtifact ve istemci ayarları kapalı skaler sözleşme, açık NLS ve substitution kapatma uygular |
| 10.3 | Doğrulandı | SqlClientRunner sabit eşleme, son kontroller, kalıcı READY ve aynı oturumda commit sırasını uygular. SqlClientIT gerçek günlük ve rollback yollarını denetler |
| 10.4 | Doğrulandı | Tam native koşum 110 senaryoyla geçti. Paket 5'te iki native apply ve iki gerçek @ dosya senaryosu aynı artifact üzerinde geçti |
| 10.5 | Doğrulandı | 43bb8cf commit'i ve sql-client-mode belgesi mevcut. Daha sonra eklenen render-sql işi madde 12 çalışma ağacındadır. Elle commit sonucu günlükte başarı sayılmaz |
| 11.1 | Doğrulandı | Seçili sipariş, bütün kararlar, yanlış hedef, bozuk paket, gerçek süreç/ağ kesintisi ve günlük kaybı için ayrı gerçek senaryolar mevcut |
| 11.2 | Kısmi | Somut plan onayı, gizlilik, paket runtime'ı, byte sınırları ve güvenli temizlik testleri mevcut. Gerçek CREATE yetkisiz hesap ve tam hacim uygulaması henüz geçmedi |
| 11.3 | Doğrulandı | Komutlar, açık etkileşimli karar ve runtime dahil geliştirme dağıtımı uygulandı. Paket 5 gerçek konsolda onay/iptali geçti. Bu sürüm adayı değildir |
| 11.4 | Doğrulandı | Standart verify, ayrı tam Oracle ve native kapıları geçti. Gerçek sürümler kayıtlıdır. Üretim şifreleme ve karar kapsamı bağımsız incelendi |
| 11.5 | Açık | Tasarım kabul 8 ve 10, gerçek TCPS, kaynakların son artifact kimliği ve sürüm adayı kapısı tamamlanmadı. Madde 12 son commit/push yapılmadı |

## Kalan iş ve kapsam sınırı

55 kontrolün 49'u mevcut kanıtla doğrulandı. Altısı kısmi, açık veya geçmiş kanıtı eksik durumundadır. Geçmişteki iki başarısız test çalıştırmasının kaydının bulunmaması ürün işlevinin yokluğu diye sunulmaz. Aynı şekilde mevcut başarılı testler geçmişte tutulmayan kaydın yerine yazılmaz.

Gerçek düşük yetkili hesap, erişimi reddedilmiş başka hesap nesnesi ve TCPS uç noktası için DBA hazırlığı gerekir. 100.000 kayıt tam uygulaması ile 64 MiB LOB uygulaması mevcut kabulde başarısızdır. Küçük kontrol veya yalnız export başarısı bu kapıları kapatmaz.

Denetim başlangıcında TCPS yapılandırmasında ayrıca uygulama işi bulundu. ConnectionProfile yalnız protokol seçimini taşıyordu. Operatör ayarında özel güven deposu, güven deposu parola referansı ve native wallet yolu yoktu. Bu nedenle özel kurum sertifikasını desteklemek yalnız uç noktanın gelmesini bekleme işi değildi.

Ardından [JDBC özel güven deposu](tcps-trust.md) eklendi. Hedefli 25 ayar ve gerçek yerel TLS testi geçti. [Bağımsız inceleme](../reviews/2026-11-16-tcps-trust-review.md) doğrulanmış bulgu bildirmedi. Üretim Java dosya sayısı 194 oldu. Bu üretim değişikliği sonrasında eski 238/212/110 sayılı koşumlar yeni kaynakların tam regresyonu olarak sunulmaz. Yeni geniş koşumlar ilerleme kaydında izlenir. Native wallet ve gerçek Oracle TCPS kabulü açık kalır.

## Native özel güven aşaması

JDBC aşamasından sonra aynı güven deposundan yalnız sertifikalı SSO üretimi eklendi. İkinci wallet ayarı gerekmez. Oracle PKI bağımlılığı operatör paketinde yer alır. 28 hedefli birim ve dört gerçek native testinin tamamı geçti. İki istemci ve iki depo türünde doğru ve yanlış güven ayrıldı. Bağımsız sekiz dosyalı kaynak incelemesinde doğrulanmış üretim kusuru bildirilmedi. Sonuç ve sınırlamalar [native TCPS incelemesindedir](../reviews/2026-11-16-native-tcps-review.md).

Güncel tam native koşumda 256 birim testi geçti ve entegrasyon sürüyor. Yeni ortak okuyucu ve bağımlılık için tam Oracle regresyonu ve yeni paket kabulü henüz sonlanmadı. Önceki geniş koşum sayıları kendi kaynak görüntülerinin kanıtıdır. Gerçek TCPS ve düşük yetkili hesap DBA hazırlığını bekler. [DBA hazırlık belgesi](dba-acceptance-prerequisites.md) gerekli bilgileri ve yetki sınırını belirtir. Bu alt bileşen altı açık audit kontrolünü tamamlanmış yapmaz.

2026-11-16 07:27:44 itibarıyla güncel üretim kaynaklarında tam Oracle 256 birim ve 212 entegrasyon, ayrı tam native 256 birim ve 114 entegrasyonla geçti. Yeni kabul aracı derlendi. Henüz oluşturulmamış paket 6 bu sonuçla kabul edilmiş sayılmaz. Kaynak sabitlemesi sonrası gerçek paket kanıtı ayrıca tutulacak. Altı açık audit kontrolü ve DBA hazırlık kapıları korunur.
