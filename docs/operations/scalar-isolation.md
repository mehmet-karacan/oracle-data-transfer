# Oracle Data Transfer sayısal yazım incelemesi

Author: Mehmet KARACAN
Date: 2026-11-16

Bu belge 100.000 kayıt kabulündeki ORA-08177 sonucunu ve ürün motorundan bağımsız kontrol deneyini kaydeder. Kesin Oracle hata kimliği veya doğrulanmış patch çözümü verilmez. Mevcut iş tablolarına yazılmadı.

## Gerçek ürün koşumu

2026-11-14 13:57 koşumunda dışa aktarma, paket doğrulama, önizleme ve karar planı geçti. Apply 350.885 ms sonra ORACLE_8177, ROLLED_BACK ve journalRecorded true döndürdü. Ayrı JDBC sorgusu hedefte yalnız başlangıçtaki ID 0 ve VALUE_NUM -1 kaydının bulunduğunu doğruladı. Kabul geçmedi ve uzlaştırma aşamasına ulaşılmadı.

Test JVM'i 512 MiB heap sınırındaydı. Örneklenen tepe kullanım 531.637.168 bayt oldu. Bu değer sınıra yakındır. Kanıt `.local/volume-rows-batched-transfer.log` ve `target/volume-reports/rows-100k-transfer-aa253c5b-3a24-4ab2-9267-103752fb4b3c.json` dosyalarıdır.

## Üründen bağımsız deney

Yalnız deneyin oluşturduğu rastgele ODT_TEST_ tablosunda iki NUMBER kolonu ve PK bulunur. Tablo SEGMENT CREATION IMMEDIATE ile oluşturulur. ID 0 kontrol kaydı commit edilir. Yeni SERIALIZABLE transaction içinde hazırlanmış INSERT ifadesiyle sıralı kayıtlar eklenir. Hedefe başka yazıcı gönderilmez. Deney sonunda rollback yapılır ve ikinci bağlantı eski kontrol kaydını doğrular.

| Koşul | Sonuç |
| --- | --- |
| Yeni tablo, INITRANS 1, SERIALIZABLE | 578 başarılı INSERT sonrasında ORA-08177 |
| Yeni tablo, INITRANS 3, SERIALIZABLE | 578 başarılı INSERT sonrasında ORA-08177 |
| Önceden 1000 satır yazılıp commit edilmiş ve DELETE ile boşaltılmış fixture, SERIALIZABLE | 1000 INSERT ve her değerin okunması geçti |
| Yeni tablo, READ COMMITTED | 1000 INSERT ve her değerin okunması geçti |

İlk iki deneyde SEGMENT_CREATED YES olarak okundu. Böylece bu örnekte yalnız segmentin varlığını denetlemek yeterli olmadı. INITRANS değişikliği sorunu gidermedi. Önceden kullanılan bloklarla sonucun değişmesi blok hazırlığına ilişkin bir hipotezi destekler. Bu sonuç hatanın bütün iç nedenini veya mevcut hedefler için genel çözümü kanıtlamaz.

Son iki kontrol, 2026-11-16 tarihli `VolumeScalarIsolationIT` koşumundadır. Üç senaryonun ikisi geçti. Yeni tablo ile SERIALIZABLE senaryosu pozitif beklentiyi karşılamadı. Başarısızlık beklenen exception olarak değiştirilmedi. Bütün senaryoların sonunda bağımsız eski hedef okuması geçti. Kanıt `.local/volume-scalar-isolation-matrix.log` dosyasıdır.

```powershell
./mvnw.cmd -B -Pvolume-it '-Dtest=MainTest' '-Dit.test=VolumeScalarIsolationIT' verify
```

Fixture hazırlama yalnız deney tablosuna aittir. Ürün hedefinde otomatik INSERT, DELETE, DDL, ara commit veya izolasyon değişimi uygulanmaz. Küçük kontrolün geçmesi 100.000 kayıt ürün kabulü sayılmaz. Büyük önceden kullanılmış blok deneyi ayrıca ölçülür.

## DBA inceleme kapsamı

Sunucunun son doğrulanan bildirimi Oracle 19.3.0.0.0 oldu. Gerçek Oracle Home RU ve tekil patch envanteri DBA tarafından doğrulanmalıdır. Küçük deney güncel ve kurumca onaylı başka 19c RU ortamında karşılaştırılmalıdır. Blok hazırlığı, alan yönetimi ve serialization koşulları Oracle desteğiyle incelenebilir. Bu başlıklar araştırma kapsamıdır, doğrulanmış kök neden değildir.

[Oracle 19c transaction belgesi](https://docs.oracle.com/en/database/oracle/oracle-database/19/adfns/sql-processing-for-application-developers.html) SERIALIZABLE ve ertelenmiş segment sınırlarını açıklar. [ORA-08177 hata açıklaması](https://docs.oracle.com/en/error-help/db/ora-08177/) hata durumunu tanımlar. Bu kaynaklar, yukarıdaki tek yazıcılı ve segmenti mevcut örneğin kesin nedenini tek başına açıklamaz.

[LOB incelemesindeki](lob-isolation.md) 64 MiB BasicFile koşumu da ORA-08177 verdi. Aynı hata kodu aynı kök nedeni kanıtlamaz. SecureFile yeniden okumasındaki ORA-01555 ayrıca açık kalır.

## 2026-11-16 büyük blok kontrol deneyi

Önceden 100.000 satır INSERT ile kullanılıp commit edilmiş ve DELETE ile boşaltılmış kendi fixture tablosunda SERIALIZABLE ile 100.000 tekil hazırlanmış INSERT tamamlandı. Ardından rollback yapıldı. İkinci bağlantı yalnız başlangıçtaki ID 0 ve VALUE_NUM -1 kaydını buldu. Deney 637.400 ms sürdü. Kanıt .local/scalar-serializable-warm-probe.log dosyasıdır. Bu akış ürün, journal, kaynak paketi veya uzlaştırma içermediğinden gerçek aktarım kabulü değildir. Önceden kullanılan bloklar ile davranış değişikliği gözlendi. Kesin Oracle kök nedeni veya mevcut hedeflere uygulanabilir genel çözüm kanıtlanmadı.
