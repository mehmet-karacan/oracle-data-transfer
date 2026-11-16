# Oracle Data Transfer taşınabilir dağıtımı

Author: Mehmet KARACAN
Date: 2026-11-14

Bu belge Windows x64 geliştirme paketinin üretimini, içeriğini ve kabul sınırlarını açıklar. Paket henüz son kabulü tamamlanmış sürüm adayı değildir. Runtime dahil paketleme sonrasında da gerçek Oracle, SQL istemcisi ve operatör kabul testleri ayrıca çalıştırılır.

## Paket üretimi

Derleme bilgisayarında PowerShell 7, Git ve Maven bağımlılıklarına erişim gerekir. Maven Wrapper depodadır. Operatör bilgisayarında Maven veya kurulu Java gerekmez. Hedef Oracle sunucusuna uygulama kurulmaz.

distribution/runtime-windows-x64.json dosyası Temurin 21.0.13+9 Windows x64 arşivinin resmî adresini, SHA-256 özetini ve kaynak revizyonlarını sabitler. Bu dosyanın amacı runtime kaynağını ve sürümünü tanımlamaktır. Parola veya yerel kullanıcı anahtarı içermez. Arşiv [Adoptium sürümlerinden](https://github.com/adoptium/temurin21-binaries/releases/tag/jdk-21.0.13%2B9) alınır. Betik arşiv özetini kendi sabit kaydıyla karşılaştırır ve yanlış arşivi açmaz.

Depo kökünden yeni bir hedef yol seçilerek çalıştırılır:

```powershell
./scripts/Build-Portable.ps1 `
  -RuntimeArchive './.local/tools/temurin-21.0.13+9.zip' `
  -Destination 'C:/innova/projeler/oracle-data-transfer/target/portable-new'
```

Betik mevcut klasörü, ZIP'i veya ZIP özetini değiştirmez. Başarısız kısmi çıktıyı kendiliğinden silmez. Çıktı üst yolu mevcut olmalıdır ve junction gibi bağlantılı yollar kabul edilmez. Arşiv girişlerinin açılacağı klasör içinde kaldığı denetlenir. Runtime yeni araç klasörüne açılır. Sistem JAVA_HOME ayarı değiştirilmez, betiğin süreç ortamı kapanışta geri yüklenir.

Her koşum yeni bir Maven derleme klasörü kullanır. Eski target/classes içeriği pakete taşınmaz. Bütün birim testleri geçtikten sonra Maven runtime ve compile bağımlılıkları, uygulama JAR dosyası ve CycloneDX SBOM hazırlanır. Test bağımlılıkları dağıtıma alınmaz. [Maven runtime kapsamı](https://maven.apache.org/plugins/maven-dependency-plugin/copy-dependencies-mojo.html) ve [CycloneDX üretimi](https://cyclonedx.github.io/cyclonedx-maven-plugin/) ilgili araçların sözleşmelerine göre kullanılır.

[Jlink](https://docs.oracle.com/en/java/javase/21/docs/specs/man/jlink.html) doğrulanmış JDK'dan runtime oluşturur. İlk Windows paketinde SQLcl dahil kullanılan modül kapsamını korumak için bütün JDK modülleri alınır. Bu nedenle paket yalnız en küçük Java modül kümesi olarak sunulmaz. Jlink'in oluşturduğu legal klasörü ve üreticinin NOTICE dosyası değiştirilmeden tutulur.

## İçerik ve doğrulama

| Konum | İçerik |
| --- | --- |
| odt.cmd | Paket içindeki runtime ile CLI başlatıcısı |
| lib | Uygulama JAR dosyası ve yalnız runtime bağımlılıkları |
| runtime | Temurin çalışma zamanı, üretici bildirimi ve Java modülü lisansları |
| metadata/bom.json | Maven uygulama bağımlılıklarının CycloneDX 1.6 listesi, sürümleri, özetleri ve lisans beyanları |
| metadata/runtime-source.json | Runtime arşiv kaynağı ve kaynak kod revizyonları |
| manifest.json | Dosya boyutları ve SHA-256 değerleri, runtime sürümü, Git kimliği ve kaynak ağacı özeti |
| examples ve docs | Sırsız örnek ayarlar ve bağlantı verilen tasarım, ilerleme ve inceleme kayıtları dahil proje belgeleri |

SBOM uygulama bağımlılıklarını kapsar. Java runtime kaynağı ayrı metadata kaydı ve üreticinin legal dosyalarıyla belirtilir. JAR içindeki özgün lisanslar korunur. Oracle JDBC ve Oracle PKI lisansları kendi JAR dosyalarının META-INF/license.txt girdilerindedir. SBOM'daki lisans beyanı bu metnin yerine geçmez. Oracle PKI özel TCPS güveninden native wallet üretir ve hedef ortama kurulmaz.

Manifest dirty alanı commit edilmemiş kaynak bulunduğunu gösterir. sourceTreeSha256 Git'in izlediği veya ignore dışında kalan kaynak dosyalarının ad ve içerik özetlerini bağlar. Geliştirme paketi releaseCandidate false taşır. Paket dosyası yanında ZIP için .sha256 dosyası üretilir. Dosya özetleri değişiklik tespitine yarar, aynı klasördeki özet dosyasının tek başına güvenilir yayıncı kanıtı olduğu varsayılmaz.

## Çalıştırma

ZIP'i tamamen açıp bir komut penceresinde `odt.cmd --help` çalıştırın. Başlatıcı kendi runtime yolunu kullanır, devralınan JAVA_TOOL_OPTIONS, _JAVA_OPTIONS, JDK_JAVA_OPTIONS ve JAVA_OPTS değerlerini alt süreçte temizler. Etkin konsolun kod sayfasını saklar ve Java başlamadan 65001 yapar. Böylece Java Console Türkçe ve Unicode karakterleri UTF-8 olarak işler. Normal çıkışta önceki aktif kod sayfası geri yüklenir ve uygulamanın çıkış kodu korunur. Süreç zorla sonlandırılırsa geri yükleme çalışmayabilir. Konsol yoksa bu değişiklik yapılmaz. Sistem Java ve kalıcı kullanıcı ayarları değiştirilmez. Kullanım ve sır eşleme kuralları [operatör rehberindedir](operator-guide.md).

Anahtarlar, aktarım dosyaları ve çalışma klasörü dağıtım dışında tutulur. SQL*Plus ve SQLcl dağıtıma dahil edilmez. Native modda güvenilir istemci yolu ayrıca seçilir. Native istemcinin Java ihtiyacı da uygulamanın runtime yolu ile karşılanır.

## Ayrı süreç kabulü

Önce ZIP yeni bir klasöre açılır. Testin yolu açılmış paketi göstermelidir:

```powershell
./mvnw.cmd -B -Pportable-it `
  '-Dodt.portable.path=C:/innova/projeler/oracle-data-transfer/target/portable-acceptance' `
  '-Dodt.test.launcher=C:/innova/projeler/oracle-data-transfer/target/portable-acceptance/odt.cmd' `
  '-Dit.test=PortableDistributionIT,SqlClientOperatorIT,OperatorWorkflowIT,TriggerApprovalOperatorIT' verify
```

Bu koşum gerçek Oracle test bağlantısı ve iki gerçek SQL istemcisini gerektirir. Her ürün komutu ayrı işletim sistemi sürecidir. Alt süreç PATH ve JAVA_HOME değerleri geçersiz konumlara ayarlanır. Hatalı Java seçenekleri başlatıcının temizleme davranışını sınar. Windows'taki mevcut JDK fiziksel olarak kaldırılmaz, ürünün bu kurulumu aramadığı ve yalnız paket runtime'ını kullandığı doğrulanır.

Komut listesine sonradan eklenen TriggerApprovalOperatorIT tam trigger inceleme ve onay akışını da kapsar. İlk ve ikinci paket kanıtları trigger komutunu içermez. Üçüncü paket için aşağıda ayrıca kanıt vardır. Trigger testinin Java içinden geçmesi ayrı süreç kabulü yerine sayılmaz.

İlk paketleme 233 birim testini geçti. ZIP'ten açılan ilk paket yardım ve gerçek seçili export/verify akışını ayrı süreçlerde tamamladı. Dosya envanteri testinde jdk.localedata lisans klasörü yanlışlıkla .local sayıldı. Test tam yol parçası karşılaştırmasına düzeltildi. Sonraki koşumda üç dağıtım testi ve iki gerçek native aktarım testi geçti. Dosya envanteri, runtime lisansları, SBOM ve iki istemcide ID eşlemesi doğrulandı.

İkinci paket ayrı Maven derleme klasöründen üretildi ve 233 birim testi geçti. Mevcut ZIP üzerine yazma ve yanlış runtime arşivi denemeleri çıktı korunarak reddedildi. Boşluk içeren açılmış dağıtım yolunda JDBC dahil bütün operatör komutlarının genişletilmiş kabulü sürmektedir. CREATE yetkisi olmayan hesap, gerçek TCPS, yüksek hacim ve kalan ürün akışları bu dağıtım kanıtıyla tamamlanmış sayılmaz.

2026-11-14 tarihinde ikinci ZIP boşluk içeren yeni bir klasöre açıldı. İki hedefli birim testi ve on bir ayrı süreç kabul senaryosu geçti. Altı OperatorWorkflowIT senaryosu JDBC apply, hedef değişimi, çevrimdışı rapor, uzlaştırma, tekrar uygulama koruması ve onaylı temizliği kapsadı. Üç PortableDistributionIT senaryosu dosya envanterini, her SBOM bileşeninin gerçek JAR özetiyle eşleşmesini, lisansları ve seçili Oracle export/verify yolunu doğruladı. İki SqlClientOperatorIT senaryosu SQL*Plus ve SQLcl üzerinden karma kararlarla commit ve child ID eşlemesini tamamladı. Hata veya atlama yoktur.

Bu testlerin kullandığı geliştirme ZIP'i 70.850.136 bayttır ve SHA-256 özeti 57f90f422b7204bbf5caea7314d52f1b451a0c4d4ef79fac23d195652ef762bb olur. Manifest 428 dosya listeler. Artifact dirty kaynak ağacından üretilmiştir ve releaseCandidate false kalır. Sonraki kaynak veya rehber değişikliğinde paket yeniden üretilmeli ve son kabul güncel artifact üzerinde yapılmalıdır.

Üçüncü geliştirme paketi 2026-11-14 tarihinde taze Maven çıktı klasöründe 233 birim testinden sonra üretildi. ZIP 70.881.293 bayt, SHA-256 5bfa2565009b047ebc31a73af3748641eb2d5caabee6759985b0dde1fbc1f8a9 değerindedir. Kaynak ağacı özeti 16753d4995b4caeeb30d0222bf76f51c3aa0b2dca0d7b53a0534fbe774c1daea oldu. Manifest 430 dosya içerir. ZIP boşluk içeren yeni klasöre açıldı. Altı hedefli birim ve on iki ayrı süreç senaryosu geçti. Böylece trigger inceleme ve onay komutu da gerçek paket sürecinde doğrulandı. Önceki paketlerdeki JDBC, SQL*Plus, SQLcl, günlük, uzlaştırma ve temizlik akışları korundu.

Etkileşimli karar ayrıca gerçek Windows konsolunda ayrı ürün süreciyle onay ve iptal olarak denendi. Alt süreç PATH ve JAVA_HOME değerleri geçersizdi. Hedef veritabanı parolası sağlanmadı. Türkçe ve emoji doğru gösterildi. Onaylı plan bağımsız okuyucuyla açıldı, hedef tabloda kayıt oluşmadığı doğrulandı. İptalde plan oluşmadı. İki koşumda da aktif kod sayfası 857'ye geri yüklendi. Geçersiz komutun çıkış kodu 2 korunurken aynı geri yükleme ayrıca gözlendi.

Bu konsol kabulü src/test/java/datatransfer/cli/InteractiveConsoleAcceptance sınıfıyla tekrar hazırlanabilir. Test sınıf yoluyla gerçek konsolda çalıştırılır. İlk argüman yeni ZIP'ten açılmış odt.cmd yoludur. İkinci argüman confirm veya cancel olur. Araç yerel test bağlantısını ve iki geçici anahtar deposunu hazırlar, ürünün ayrı sürecine konsolu devreder. confirm akışında choose 1 INSERT_PRESERVE, finish ve gösterilen planHash girilir. Ayrıntı için show 1 source, ardından JSON dizesi olarak NOTE ve SHOW 1 kullanılabilir. cancel akışında quit girilir. Başarı CONSOLE_ACCEPTANCE_OK ile bildirilir. Bu sınıf Maven'in otomatik IT listesine dahil değildir ve ürün dağıtımına girmez.

Üçüncü artifact da releaseCandidate false durumundadır. Belge ve kaynak açıklamaları paketlemeden sonra güncellendi. Son teslim için yeniden üretim ve kabul gerekir. Java Console ile varsayılan dosya kodlamasının ayrılığı [Java 21 kodlama belgesinde](https://docs.oracle.com/en/java/javase/21/intl/supported-encodings.html) açıklanır.

2026-11-16 tarihinde dördüncü geliştirme paketi 238 birim testiyle üretildi. Bütün proje belgeleri kopyalandı. Böylece operatör rehberlerinden tasarım, ilerleme ve inceleme kayıtlarına verilen yerel bağlantılar da pakette bulundu. ZIP yeniden özetlenip boşluk içeren yeni klasöre açıldı. On beş ayrı süreç senaryosu geçti. Dosya envanteri, SBOM, lisanslar, kurulu Java yoluna dayanmadan komutlar, JDBC ve iki native apply yolu, gerçek @ dosya kullanımı, trigger onayı, yeniden uygulama koruması ve günlük sınırları doğrulandı. Native dosya yardımcısı da paket runtime'ını JAVA_HOME olarak kullandı ve PATH geçersiz tutuldu.

Bu artifact releaseCandidate false durumundadır. Geniş Oracle ve native koşumlarda görülen zaman aşımı, hacim ve DBA hazırlığı gerektiren kabul koşulları açık kalır. Artifact ve koşum özetleri [ilerleme kaydındadır](../implementation-progress.md). Yeni test veya belge değişiklikleri son kaynak kimliği için final paketlemede tekrar değerlendirilecektir.

## Fiziksel süreç sonlandırma kabulü

2026-11-16 04:50 koşumunda PortableProcessCutIT iki sınır noktasında geçti. Dördüncü ZIP'ten açılmış runtime ve uygulama JAR'ları kullanıldı. Test yardımcısı Windows JDI paylaşımlı bellek bağlantısıyla yalnız kendi alt sürecini izledi. TCP hata ayıklama portu açılmadı. Ürün koduna test kancası eklenmedi ve değişken değerleri okunmadı.

İlk durumda JDBC commit metoduna girişte bütün Java thread'leri askıdayken süreç zorla sonlandırıldı. İkinci durumda aynı metodun normal dönüş olayı yakalanıp terminal günlük kaydı yazılmadan süreç sonlandırıldı. Bağımsız Oracle bağlantısı ilk durumda yalnız eski kontrol kayıtlarını, ikinci durumda yeni parent 100 ve ona bağlı birleşik child anahtarını da gördü. İki günlükte de READY_TO_COMMIT vardı ve kurtarma COMMIT_UNKNOWN üretti. Gözlem sonucu commit geçmişinin kanıtı sayılmadı. Veritabanı parolası sağlanan gerçek tekrar girişimleri ve temizlik reddedildi.

Ardından yalnız teste ait şifreli günlük özel yedeğe kopyalanıp silindi. Günlük raporu reddedildi. Korunan claim, gerçek tekrar girişimini yeni ID tahsisi veya DML öncesinde engelledi. Anahtarlar ve yedek kanıt korundu. Bu deney bütün workspace veya claim kaybını, güç kesintisini ya da ağ bağlantısını fiziksel koparmayı kapsamaz. Kanıt .local/portable-physical-process-cut-classpath.log dosyasıdır. İlk koşumdaki test classpath hatası .local/portable-physical-process-cut.log içinde korunur.

Yeniden koşumda yukarıdaki komutta -Dit.test=PortableProcessCutIT seçilir. Kabul Windows ve JDI desteği olan paket runtime'ını gerektirir. Son kaynaklardan üretilecek artifact üzerinde aynı test ayrıca çalıştırılmalıdır.

## Seçili sipariş kabulü

2026-11-16 05:07 koşumunda PortableOrderSelectionIT dördüncü pakette geçti. Yalnız iki sipariş, ortak müşteri ve ürün ile iki sipariş satırı şifreli pakete ve hedefe taşındı. İzin verilmeyen ters yoldan aynı müşterinin diğer siparişi alınmadı. Hedefte aynı eski müşteri ve ürün ID'lerini kullanan farklı iş kayıtları korundu. Yeni ID'ler ve birleşik child anahtarları bağımsız sorgularla doğrulandı. Şifreli günlük ve salt okunur reconcile sonucu da denetlendi. Tekrar apply yeni ID tüketmeden engellendi. Kanıt .local/portable-selected-orders-acceptance.log dosyasıdır.

Bu senaryo yukarıdaki komutta -Dit.test=PortableOrderSelectionIT seçilerek çalıştırılır. Düşük yetki veya TCPS kabulünün yerine geçmez. Son kaynaklardan üretilecek artifact üzerinde tekrar gerekir.

## Paket girdisi güvenliği

PortableInputSafetyIT dördüncü paket üzerinde 2026-11-16 05:16 koşumunda iki senaryoyla geçti. Gerçek iş anahtarı çakışmasında yeni ID kararı reddedildi, açık yeniden kullanım kararı ise eski hedefi korudu. Bozuk GCM etiketi, bozuk manifest imzası, eksik parça, kesilmiş dosya ve yanlış RSA alıcı anahtarıyla beş gerçek apply girişimi workspace oluşmadan durdu. Hedef ve sequence bağımsız kontrol edildi. Ardından özgün paket aynı geçerli planla uygulanabildi. Test dosyaları ve anahtarlar yalnız geçici fixture'a aittir. Kanıt .local/portable-input-safety-acceptance.log dosyasıdır.

Yeniden koşumda -Dit.test=PortableInputSafetyIT seçilir. Son kaynaklardan üretilecek artifact üzerinde tekrar gerekir.

## Yeniden kullanım ve dışlama

PortableDecisionEffectsIT dördüncü pakette 2026-11-16 05:18 koşumunda geçti. SKIP_REUSE eski parent kaydını değiştirmeden yeni child bağlantısını gerçek hedef ID'ye taşıdı. Başka parent ve child için verilen ayrı SKIP_EXCLUDE kararları bu kayıtları hedef dışında tuttu. Dışlanan parent altında yeni child bırakılan ilk karar seti reddedildi. Şifreli günlük, gerçek tablo sonuçları ve sequence tüketimi bağımsız kontrol edildi. Kanıt .local/portable-decision-effects-acceptance.log dosyasıdır. Yeniden koşumda -Dit.test=PortableDecisionEffectsIT seçilir.

Yeni paket üretimi bu rehberdeki bütün gerçek süreç senaryolarını birlikte çalıştırmalıdır. Kapsam PortableDistributionIT, OperatorWorkflowIT, TriggerApprovalOperatorIT, SqlClientOperatorIT, SqlClientRenderOperatorIT, PortableProcessCutIT, PortableOrderSelectionIT, PortableInputSafetyIT, PortableDecisionEffectsIT ve OperatorTargetIdentityIT olur. Tarihli kanıtlar ve son artifact özeti paket üretildikten sonra ayrı kabul kaydında tutulur. Yeni artifact bütün ürün kabulü anlamına gelmez. Hacim, düşük yetkili hesap ve gerçek TCPS koşulları ayrıca geçmelidir.
