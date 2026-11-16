# Oracle Data Transfer kabul izleme tablosu

Author: Mehmet KARACAN
Date: 2026-11-14

Bu belge [tasarımdaki on iki kabul koşulunu](../design/oracle-secili-veri-aktarimi-tasarim.md) mevcut kanıtla eşler. Bileşen testinin başarılı olması son operatör veya dağıtım kabulünün tamamlandığı anlamına gelmez. Açık kalan koşullar kapsamdan çıkarılmaz.

## Kanıtın sürümü

2026-11-16 05:05 tam JDBC Oracle koşumunda 238 birim ve 212 gerçek Oracle testi geçti. Komut `./mvnw.cmd -B -Poracle-it -DforkCount=1 verify` oldu. Yerel koşum kaydı `.local/operator-physical-cut-oracle-regression.log` dosyasıdır. Aynı gün 04:47 tam native koşumunda 238 birim ve 110 canlı test geçti. Kanıt .local/operator-check-binding-native-regression.log dosyasıdır. İki koşumda hata veya atlama yoktur. Hacim ve taşınabilir dağıtım testleri ayrı profillerdedir. Bu koşumlar onların yerine geçmez.

Çalışma ağacı henüz son kabul commit'i değildir. Son artifact, bu kaynaklarla yeniden üretilmeli ve kendi hash'i üzerinden doğrulanmalıdır. Önceki geliştirme ZIP'leri yeni kaynakların kanıtı sayılmaz.

## Tasarım koşulları

| No | Gerekli sonuç | Mevcut kanıt | Açık kapsam |
| --- | --- | --- | --- |
| 1 | İki seçili sipariş ve gerekli bağımlılıklar gelir, diğer siparişler gelmez | `SelectionIT.keepsPathScopedTraversalAndDeduplicatesSharedParent` ve `PortableOrderSelectionIT` geçti. Dördüncü paketin komutlarıyla 101 ve 102, ortak müşteri, iki satır ve tek ürün taşındı. Paket bağımsız açıldı. Aynı müşterinin 103 numaralı siparişi ve başka müşterinin 104 numaralı siparişi gelmedi | Son kaynaklardan üretilecek artifact üzerinde tekrar |
| 2 | Aynı ID altındaki farklı iş kaydı güncellenmez veya parent olarak kullanılmaz | `TargetSnapshotReaderIT.samePkDifferentBusinessRecordIsNotReusable` eşleşmeyi UNVERIFIED bırakır. Etkileşimli komutta ilgisiz hedef korunur. `OperatorTargetIdentityIT` farklı veritabanı kimliğine bağlı geçerli imzalı planı canlı hedefte reddeder ve eski değeri doğrular | Son artifact üzerinden tekrar. Kimlik testi gerçek ikinci veritabanı yerine test yardımcısıyla değiştirilmiş kimlik kullanır |
| 3 | Yeni parent ID bütün seçili child ve birleşik FK değerlerine yansır | `KeyMappingIT` bileşenleri ve dördüncü pakette `PortableOrderSelectionIT` geçti. Müşteri ve ürün 100, sipariş ID kümesi 100 ve 101 oldu. Birleşik child anahtarları ve satır değerleri bağımsız JOIN ile doğrulandı. Eski hedef müşteri, ürün, sipariş ve child korundu. Günlükte altı gerçek eşleme vardı | Son kaynaklardan üretilecek artifact üzerinde tekrar |
| 4 | SKIP_REUSE ve SKIP_EXCLUDE açık ve farklı sonuç verir | `PortableDecisionEffectsIT` dördüncü pakette geçti. Bir parent açık SKIP_REUSE ile korundu ve yeni child gerçek hedef ID 90'a bağlandı. Diğer parent ve child ayrı SKIP_EXCLUDE kararlarıyla gelmedi. Dışlanan parent için yeni child kararı önce reddedildi. Eşleme, tablo sonuçları ve sequence bağımsız doğrulandı | Son kaynaklardan üretilecek artifact üzerinde tekrar |
| 5 | Başka unique çakışması yeni ID ile gizlenmez | `DecisionPlannerIT` bileşenleri ve dördüncü pakette `PortableInputSafetyIT` geçti. Tek doğrulanmış iş anahtarı adayı raporlandı. INSERT_NEW kararı plan üretmeden reddedildi. Aynı hedefe açık SKIP_REUSE kararı uygulanabildi. Eski hedef ve sequence korunmuştu | Son kaynaklardan üretilecek artifact üzerinde tekrar |
| 6 | Önizleme sonrası değişmiş hedefe yazılmaz veya işlem geri alınır | `ApplyEngineIT.stalePreviewStopsBeforeBusinessDml` DML başlamadığını denetler. `OperatorWorkflowIT` değişmiş hedefte ROLLED_BACK ve mevcut değerlerin korunmasını doğrular | Son artifact ile aynı hata yolu |
| 7 | Bozuk parça, yanlış anahtar, geçersiz imza veya eksik paket DML başlatamaz | `PortableInputSafetyIT` dördüncü pakette geçerli imzalı manifeste bağlanmış bozuk GCM etiketi, geçerli JWE içindeki bozuk PS256 imzası, eksik parça, kesilmiş dosya ve yanlış alıcı özel anahtarıyla beş gerçek apply girişimini reddetti. Gerçek bağlantı sırları vardı. Workspace oluşmadı, hedef değişmedi ve sequence tüketilmedi. Özgün paket ardından commit edildi | Son kaynaklardan üretilecek artifact üzerinde tekrar |
| 8 | NUMBER, Türkçe metin, tarih, NULL, boş LOB ve büyük alanlar kayıpsız taşınır | `OracleValueCodecIT` gerçek skaler dönüşleri, `PackageWriterIT` boş ve NULL LOB ayrımını doğrular. Küçük LOB ve üretilen anahtar testleri geçer | 64 MiB LOB kabulü başarısız. SecureFile ile yeniden okuma ORA-01555, ayrı BasicFile koşumu ORA-08177 verdi. Ayrıntı [LOB incelemesindedir](lob-isolation.md) |
| 9 | Commit yanıtı kaybolunca otomatik yeniden yükleme yapılmaz | `PortableCommitResponseIT` paket 5 uygulamasında gerçek TCP commit yanıtını bekletip bağlantıyı kapattı. Ürün süreci öldürülmeden günlüğe açık COMMIT_UNKNOWN yazdı. Bağımsız yeni hedef, ID/FK eşlemesi, tekrar ve temizlik engeli doğrulandı. Kesintisiz kontrol COMMITTED verdi. Fiziksel süreç sonlandırma ve günlük kaybı testleri ayrıca geçti | Yeni testler son kaynak artifact'ına dahil edilmeli. [Ağ kabulü sınırları](network-fault-acceptance.md) geçerlidir. Workspace ile claim birlikte kaybolursa tek uygulama güvencesi verilmez |
| 10 | CREATE TABLE veya PROCEDURE yetkisi olmayan hesapla desteklenen aktarım biter | Ürün DDL göndermeme kontrolü mevcut | Ayrı hesap yok. Kullanıcı DBA hazırlığı gerektiğini bildirdi. Mevcut yetkili fixture hesabı bu kabulün yerine geçmez |
| 11 | SQL*Plus ve SQLcl desteklenen aynı plan için aynı sonucu üretir | `SqlClientOperatorIT` iki gerçek istemcide karma karar, yeni ID, birleşik child anahtarı ve eski hedefin korunmasını doğrular. `SqlClientRenderOperatorIT` açık dosyayı kendi klasöründen gerçek @ komutuyla iki istemcide çalıştırır. 2026-11-16 04:47 tam native koşumunda 238 birim ve 110 canlı test geçti | Son dağıtım ayrıca doğrulanmalı. SQLPlus Türkçe tam dosya yolunda başarısız olduğundan belgelenmiş göreli çağrı kullanılmalı |
| 12 | Log, hata raporu ve komut satırında sır veya açık hassas kayıt bulunmaz | Operatör testleri parola ve iş değeri işaretlerini çıktı kanallarında arar. Normal raporlar değer yerine durum, kolon ve kimlik özetlerini verir. Ayrıntı gösterimi ayrı açık operatör seçimi ister | Son hata yolları ve son artifact için bağımsız güvenlik incelemesi. Bellek, swap ve crash dump koruması araç tarafından mutlak garanti edilmez |

## Son kabul için ek kapılar

| Kapı | Durum ve gerekli kanıt |
| --- | --- |
| 100.000 kayıt kapasitesi | Export ve PLAN senaryoları geçti. Tam ürün denemesinde apply ORA-08177 ile geri alındı ve eski hedef bağımsız doğrulandı. Reconcile aşamasına ulaşılmadı. [Sayısal yazım incelemesi](scalar-isolation.md) ürün dışındaki tekrar deneyini içerir. Tam koşumda örneklenen heap 531.637.168 bayt ile 512 MiB sınırına yakındı |
| Gerçek TCPS | Uç nokta ve güven deposu yok. DBA hazırlığı gerekiyor. Geçerli sertifika ile bağlantı ve yanlış güven bilgisiyle bağlantının reddi gerçek ortamda doğrulanmalı |
| Açık SQL çıktısı | render-sql özel dosya, hedef ve şema kontrolü, kilitli ön görüntü, SQL son görüntü özetleri ve kalıcı sabit ID eşlemesiyle bağlandı. İki native CLI ve iki gerçek dosya açma testi güncel tam native koşumda geçti. Betik commit göndermeden operatöre bırakır. Elle sonuç günlüğü başarı sayılmaz. Son dağıtım kabulü ayrıca açık |
| Bağımsız inceleme | [2026-11-16 kaynak incelemesi](../reviews/2026-11-16-independent-review.md) tamamlandı. Şifreleme ve karar kapsamında doğrulanmış bulgu yok. Bağımsız SQL incelemesindeki CHECK onay boşluğu hedefli testle düzeltildi ve yeniden incelendi. Güncel geniş koşumlar ve son artifact kabulü ayrıca açık |
| Son dağıtım | Son kaynaklardan yeni runtime dahil paket, SBOM, lisanslar, dosya hash'leri ve kaynak kökeni oluşturulmalı. Paket kendi Java'sıyla ve iki gerçek SQL istemcisiyle sınanmalı |
| Son commit ve push | İlgili madde ancak gerekli doğrulamalar tamamlandıktan sonra Türkçe ASCII mesajla commit edilip geliştirme dalına push edilir. Main'e otomatik merge yapılmaz |

Bu tablo çalışma sırasında güncellenir. Koşul tamamlandı denebilmesi için adı verilen testin yalnız bulunması yeterli değildir. Doğru kaynak veya artifact üzerinde çalıştırılmış sonuç, bağımsız veri kontrolleri ve ilgili açık kapsam birlikte değerlendirilir.
