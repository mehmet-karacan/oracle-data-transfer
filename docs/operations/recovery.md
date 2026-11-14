# Oracle Data Transfer kesinti incelemesi

Author: Mehmet KARACAN
Date: 2026-11-14

## Güncel durum

RunRecovery şifreli günlüğü yükler. Reconciler mevcut hedefi salt okunur karşılaştırır. Onuncu madde temiz Oracle regresyonuyla tamamlandı. 175 birim ve 180 canlı Oracle testi geçti. Operatör komutlarına bağlama on ikinci maddedir. Bu belge bütün ürünün kabul kaydı değildir.

## Günlüğü yükleme

`RunRecovery.load(path, keys)` kapalı günlükte salt okunur dosya kilidi alır. Bütün çerçevelerin şifrelemesini, imzasını, çalışma kimliğini, sırasını ve önceki içerik bağını denetler. İlk olay HEADER olmalıdır. Dosya kimliğiyle farklı HEADER, yinelenen HEADER, eksik karar bağı ve geçersiz olay sırası reddedilir. Son çerçeve bozuksa önceki geçerli olaylar kısmi kurtarma sonucu olarak verilmez.

RecoverableRun kaydedilmiş aşamayı ve kesinti sonrası yorumunu ayrı verir. READY_TO_COMMIT terminal kayıt yokken COMMIT_UNKNOWN olur. APPLYING aşaması kendiliğinden ROLLED_BACK olmaz. COMMITTED, ROLLED_BACK ve açık COMMIT_UNKNOWN birbirine dönüştürülmez. Okuyucu veritabanına bağlanmaz, dosyayı değiştirmez ve yeni ID üretmez.

Kararlar, tahsisler ve gerçek hedef eşlemeleri değişmez koleksiyonlardır. Ön ve son görüntüler bellekte kolon başına SHA-256 özetiyle tutulur. Büyük skaler içerikler ikinci kez kalıcı bellekte biriktirilmez. LOB özetinde paket içi referans adı yerine tip, içerik özeti ve uzunluklar karşılaştırılır. Gerçek önceki değerler şifreli olaylarda kalır. Bunları otomatik ters DML üretmekte kullanan bir özellik yoktur.

## Hedef gözlemi

`Reconciler.inspect(session, run)` ayrı bir okuma oturumunda hedef kimliğini kontrol eder. Okunacak tabloların erişimini, anahtarlarını, kolonlarını ve görünürlük politikalarını denetler. Bütün iş satırlarını aynı SCN üzerinden SELECT ile okur. İşlem sonunda okunan tabloların metadata bilgisi yeniden kontrol edilir. Kaydı kilitlemez, DML veya sequence çağrısı yapmaz, commit veya rollback göndermez. Oturum çağırana aittir.

| Sonuç | Anlamı |
| --- | --- |
| OBSERVED_BEFORE | Karşılaştırılabilen bütün etkin kayıtlar önceki durumu gösteriyor ve en az biri sonraki durumdan ayrılıyor |
| OBSERVED_AFTER | Karşılaştırılabilen bütün etkin kayıtlar beklenen sonraki durumu gösteriyor ve en az biri önceki durumdan ayrılıyor |
| AMBIGUOUS | Görüntü eksik, farklı, karışık, okunamıyor veya önceki ve sonraki durum ayırt edilemiyor |

INSERT için önceki durum gerçek sonuç eşlemesindeki hedef anahtarın bulunmamasıdır. UPDATE için kayıt yokluğu önceki durum sayılmaz. SKIP_REUSE ön ve son görüntüsü aynıysa tek başına commit sonucunu ayırt etmez. Eksik gerçek eşleme veya son görüntü için yeni anahtar tahmin edilmez. Değişmiş LOB içeriği skaler kolonlar aynı olsa bile farktır.

Rapor günlüğün durumunu değiştirmez. OBSERVED_AFTER geçmiş commit yanıtını kanıtlamaz. Başka bir işlem aynı son değerleri yazmış olabilir. OBSERVED_BEFORE de oturumun sonlandığını veya geçmişte hiç commit olmadığını kanıtlamaz. Yeni karar ya da tekrar yükleme izni çıkarılmaz. Belirsiz çalışma operatör incelemesinde kalır.

## Yeniden çalışma ve geri dönüş

Yerel claim dosyası kapatılınca silinmez. Aynı plan COMMITTED veya ROLLED_BACK olsa da aynı claim üzerinden tekrar uygulanamaz. Rollback sonrası yeni önizleme ve karar gerekir. Çözülmemiş çalışmanın journal veya claim kaydı genel temizlikle kaldırılmamalıdır.

Commit sonrası sıradan ROLLBACK eski veriyi geri getirmez. Geri dönüş ayrı bir plan gerektirir. Hedefte sonradan yapılan değişiklikler korunmalıdır. LOB ön görüntüsü içerik özeti taşır, eski LOB içeriğinin yedeği değildir. İlk sürüm otomatik telafi veya ters işlem uygulamaz.

Geçerli son çerçevelerin bütünüyle silinmesi bağımsız sabitleme kaydı olmadan saptanamaz. Terminal çerçevenin kaybıyla READY_TO_COMMIT kalırsa belirsiz kabul edilir. Daha eski geçerli bir sona dönülmesi geçmiş dosya uzunluğunu kanıtlamaz. Yerel kayıt kaybı, başka çalışma klasörü veya başka bilgisayar için mutlak tek uygulama garantisi verilmez.

## Kanıt sınırları

Canlı testlerde gerçek Oracle UPDATE, BLOB değişimi, commit ve rollback yapılır. Commit başarılı olduktan sonra JDBC yanıtı hata olarak enjekte edilir. Bu test fiziksel ağ kesme testi değildir. SELECT dışı SQL ve transaction kontrolünü engelleyen bağlantı sarmalayıcısı uzlaştırmanın salt okunur sınırını denetler. Güncel test sayısı ve tam kabul durumu [ilerleme kaydındadır](../implementation-progress.md).
