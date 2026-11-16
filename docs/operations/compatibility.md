# Oracle Data Transfer uyumluluk kanıtları

Author: Mehmet KARACAN
Date: 2026-11-14

Bu belge geliştirme ortamında gerçekten çalıştırılan bileşenleri ve açık kabul koşullarını ayırır. Genel Oracle sürüm desteği veya sürüm adayı onayı değildir. Son durum ve koşum kayıtları [uygulama ilerlemesindedir](../implementation-progress.md).

## Ölçülen ortam

| Bileşen | Gözlenen değer | Kanıtın sınırı |
| --- | --- | --- |
| Oracle sunucusu | Oracle Database 19c Enterprise Edition, Version 19.3.0.0.0 | 2026-11-14 canlı JDBC metadata bildirimi. Diğer RU ve Oracle sürümleri bu kayıtla doğrulanmaz |
| Oracle JDBC | ojdbc17 23.26.4.0.0 | Canlı bağlantı sürüm bildirimi ve paket bağımlılığı |
| Java | Eclipse Temurin 21.0.13+9-LTS, Windows x64 | Doğrulanmış dağıtım arşivi ve bu runtime ile birim, Oracle ve taşınabilir paket koşumları |
| İşletim sistemi | Microsoft Windows NT 10.0.26300.0 | Geliştirme makinesindeki Windows sürüm bildirimi. Başka Windows derlemeleri, Linux ve macOS kabulü yapılmadı |
| SQL*Plus | 19.33 | Gerçek Windows istemcisiyle gözetimli aktarım testleri |
| SQLcl | 26.2 | Gerçek Windows istemcisiyle gözetimli aktarım testleri |
| Bağlantı | TCP | Mevcut test bağlantısı. Gerçek TCPS koşumu yerine geçmez |

Sunucu sürümü istemci sürümünden türetilmez. Sunucu için ayrıca patch envanteri alınmış gibi beyan verilmez. Bu tablo yalnız yukarıdaki ölçümleri kaydeder. Test hesabının CREATE yetkileri vardır. Fixture DDL yetkisi, ürünün hedefte ek kurulum gerektirdiği anlamına gelmez ancak CREATE yetkisiz kabulünü de kanıtlamaz.

## İşlev ve koşum kapsamı

2026-11-14 13:48 tam Oracle koşumu 233 birim ve 200 gerçek Oracle testiyle geçti. Seçim, ilişkiler, tip kodlama, şifreli paket, çakışma, karar, ID eşleme, JDBC uygulama, kurtarma, operatör komutları, trigger tanım değişiklikleri ve toplu kaynak ile hedef okumaları bu koşumdadır. Komut `./mvnw.cmd -B -Poracle-it -DforkCount=2 verify` oldu. Native istemci testleri ayrı `sqlclient-it` profiliyle çalıştırılır. İki profilin aynı çağrıda kullanılması tüm Oracle testlerinin çalıştığı anlamına gelmez.

2026-11-16 05:05 güncel tam Oracle koşumu 238 birim ve 212 canlı testle geçti. Komut ./mvnw.cmd -B -Poracle-it -DforkCount=1 verify oldu. Yeni CHECK metadata özeti ve güncel operatör kaynakları bu koşumdadır. Önceki geniş koşumda metadata zaman aşımı alan GeneratedKeyIT beş senaryosuyla geçti. Kanıt .local/operator-physical-cut-oracle-regression.log dosyasıdır. Önceki hatanın kök nedeni bu başarıyla kanıtlanmaz. Hacim ve ayrı süreç testleri bu profile dahil değildir.

JDBC ve SQL istemcisi yollarının desteklediği tip ve ID üretimi aynı değildir. Native sınırlamalar [SQL istemcisi rehberinde](sql-client-mode.md) açıklanır. Desteklenmeyen bir kombinasyon JDBC'ye sessizce çevrilmez. Canlı metadata ve profil denetimi geçmeden aktarım uygulanmaz.

Trigger onayı için hem gövde hem tam kaynak tanımı görünür olmalıdır. Tanım ALL_SOURCE üzerinden okunur. Gövde, WHEN koşulu veya FOLLOWS sırası değiştiğinde önceki özet geçersiz olur. Çağrılan başka kodun değişmediği bu özetle kanıtlanmaz. İnceleme sınırları ve onay biçimi [operatör rehberindedir](operator-guide.md).

Java dahil geliştirme ZIP'i ayrı süreç testleriyle çalıştırıldı. Alt süreç ortamında kurulu Java yolları kullanılamaz hale getirildi, paket runtime'ı kullanıldı. Bu kabulün tam kapsamı, artifact özeti ve daha sonra eklenen komutların durumu [dağıtım rehberindedir](portable-distribution.md). Eski ZIP'in yeni kaynakları içerdiği varsayılmaz.

## Açık kabul koşulları

2026-11-16 04:47 tam native koşumunda 238 birim ve 110 canlı test geçti. CHECK onay bağlaması, SQL*Plus ve SQLcl uygulaması, gerçek @ dosya çağrıları ve SQL kontrol bileşenleri aynı koşumda doğrulandı. Kanıt .local/operator-check-binding-native-regression.log dosyasıdır. Önceki 85 senaryolu koşumdaki üç ROLLBACK_UNCONFIRMED ve daha sonraki 104 senaryolu koşumdaki metadata zaman aşımı kayıtları korunur. Güncel başarılı koşum önceki hataların kök nedenini kanıtlamaz. Hacim ve son artifact kabulü ayrıca açık kalır.

| Koşul | Mevcut durum |
| --- | --- |
| CREATE yetkisi olmayan ayrı hesapla ürün aktarımı | DBA hesabı hazırlamalı. Mevcut yetkili hesap ve SET ROLE NONE testi bunun yerine geçmez |
| Gerçek TCPS bağlantısı ve sertifika doğrulaması | DBA uç nokta ve güven deposu bilgilerini hazırlamalı |
| 100.000 kayıt ile uçtan uca kapasite | Dışa aktarma, paket doğrulama, hedef önizlemesi ve karar planı geçti. 100.001 kayıt reddi doğrulandı. Tam uygulama ORA-08177 ile geri alındı ve eski hedef bağımsız doğrulandı. Kabul geçmedi. [Sayısal yazım incelemesi](scalar-isolation.md) |
| 64 MiB gerçek Oracle BLOB ile uçtan uca kapasite | Export, verify, preview ve decide geçti. SecureFile yeniden okuması ve BasicFile uygulaması farklı hatalarla geri alındı. BasicFile koşumunda eski hedef SHA-256 değeri bağımsız okundu. Kabul geçmedi |
| Trigger komutunun taşınabilir dağıtımda ayrı süreç testi | Üçüncü geliştirme ZIP'inde 2026-11-14 tarihinde geçti |
| Etkileşimli karar | 46 kayıtla karar ve ayrı JDBC uygulama testi geçti. Yeni ZIP'te gerçek konsol onayı ve iptali de doğrulandı |
| Fiziksel süreç sonlandırma ve günlük kaybı | Dördüncü paketin gerçek Java süreci commit girişinde ve normal dönüşte zorla kapatıldı. İki senaryo geçti. Eski veya yeni hedef, COMMIT_UNKNOWN, ID/FK eşlemesi ve günlük kaybolsa da korunan claim ile tekrar engeli doğrulandı. Ağ, elektrik veya bütün workspace kaybı deneyi değildir |
| Açık SQL çıkarma | render-sql, iki gerçek @ dosya çağrısı, kalıcı sabit ID ve açık commit/rollback kontrolü güncel tam native koşumda geçti. Türkçe ve boşluk içeren klasörde dosyanın kendi klasöründen göreli @transfer.sql çağrısı kullanıldı. SQLPlus Türkçe tam yol sınırlaması işletim rehberindedir. Son dağıtım kabulü açık |
| Son sürüm adayı | Bağımsız kaynak incelemeleri ve dördüncü geliştirme paketinin on beş ayrı süreç senaryosu geçti. Bütün kabul koşulları ve son artifact doğrulaması tamamlanmadı |

Test edilmiş küçük fixture senaryoları bütün veri hacimlerine, ağ kesintilerine veya Oracle özelliklerine genellenmez. Gerçek ortamda metadata görünürlüğü, VPD, trigger yan etkileri, ID üretimi, karakter kümeleri ve tablo yapısı profil için ayrıca denetlenir.

2026-11-14 13:41 hacim koşumu 100.000 sayısal PK kaydının önizlemesini 36.926 ms ve karar planını 12.983 ms içinde tamamladı. Şifreli önizleme tekrar açılarak bütün anahtarlar ve eşleşme bulunmaması bağımsız doğrulandı. Hedefteki ilgisiz kayıt korundu. Test JVM'i 512 MiB heap sınırındaydı ve örneklenen tepe kullanım 523.013.120 bayt oldu. Bu değer sınıra yakındır. Daha karmaşık adaylar, farklı veri tipleri veya tam uygulama için bellek kabulü değildir. Kanıt `.local/volume-rows-batched-plan.log` ve `rows-100k-plan-9ff4d0d7-cc77-4b55-9378-d108ff55af64.json` raporudur.

Hacim koşumları ve ölçüm kapsamları [hacim kabulü rehberindedir](volume-acceptance.md). 2026-11-14 salt okunur V$VERSION BANNER_FULL sorgusu sunucuyu 19.3.0.0.0 olarak bildirdi. DBA_REGISTRY_SQLPATCH sorgusunda kayıt görülmedi. Bu sonuç Oracle Home ikili patch envanterini doğrulamaz. Küçük izole LOB deneyinde BasicFile ile SERIALIZABLE ve SecureFile ile READ COMMITTED kontrolleri geçti. SecureFile ile SERIALIZABLE güncelleme sonrası yeniden okuma ORA-01555 verdi. Ürün izolasyonu ve hedef tablo saklama ayarları değiştirilmedi. Deneyler ve DBA inceleme kapsamı [LOB bulgu notundadır](lob-isolation.md).

2026-11-14 12:10 ayrı native regresyonunda iki hedefli birim ve 75 gerçek SQL istemcisi testi geçti. Hata veya atlama yoktur. Bu koşum yeni trigger metadata özetinin mevcut SQL*Plus ve SQLcl yollarıyla uyumunu doğrular. Yeni review-triggers komutunun taşınabilir artifact kabulü ayrıca yapılacaktır.

2026-11-16 07:12 güncel özel TCPS güven koduyla tam native koşumda 256 birim ve 114 gerçek istemci entegrasyonu geçti. SQL*Plus 19.33 ve SQLcl 26.2, JKS ve PKCS12 için yerel TLS kontrolünde doğru ve yanlış güveni ayırdı. Yerel sunucu Oracle protokolü uygulamaz. Bu kanıt gerçek Oracle TCPS veya yeni son paket kabulünün yerine geçmez. Kaynak kaydı `.local/operator-native-tcps-full-regression.log` dosyasıdır.

2026-11-16 07:27 tam Oracle koşumu güncel TCPS ve ortak depo okuyucusuyla 256 birim ve 212 Oracle entegrasyon testini hatasız geçti. Native koşum ayrı olarak 256 birim ve 114 entegrasyonla geçti. Gerçek TCPS sunucusu, düşük yetkili hesap ve hacim kabulü bu normal regresyonlardan ayrı açık kalır.
