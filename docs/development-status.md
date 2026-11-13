# İlk geliştirme durumu

Author: Mehmet KARACAN
Date: 2026-11-14

Oracle Data Transfer için bu çalışma repo hazırlığı, proje iskeleti ve aktarım profili temelini uygular. Tasarımın geri kalanını tamamlanmış saymaz.

## Uygulananlar

- Mevcut boş private GitHub reposu yerel çalışma klasörüne bağlandı.
- Git kullanıcı ve e-posta ayarları yalnız repo düzeyinde yapıldı. HTTPS kimlik doğrulaması Git Credential Manager kullanır.
- Yerel token ve Oracle bilgileri Git dışında tutulan credentials.env dosyasına ayrıldı. Bu dosyanın içeriği dağıtıma alınmaz.
- Java 21 hedefi, Maven 3.9.16 Wrapper ve sürümü sabitlenmiş bağımlılıklar eklendi.
- JSON Schema, profil modelleri, boyutu sınırlı okuyucu ve semantik doğrulayıcı eklendi.
- Kayıt anahtarında tip ve kolon sırası korunur. NUMBER değerleri kayıpsız ve eşitliğe uygun normalize edilir.
- İzin verilen Oracle test ortamı için açıkça etkinleştirilen bağlantı ve fixture testi eklendi.

## Kapsam kararları

Kullanıcının belirttiği yeni ve boş çalışma klasöründe codex/profile-foundation dalı kullanıldı. Ayrı worktree oluşturulmadı. İlk README main dalına gönderildi, geliştirme ayrı daldadır.

Planın bu aşamada kullanılmayan paketleme, karar ve yükleme modelleri boş sınıflar halinde üretilmedi. İlgili görevlerde gerçek sözleşmeleriyle eklenecekler. Bunun maliyeti, ilerleyen görevlerin model alanlarını ayrıca kesinleştirmesidir.

İlk profil sözleşmesi normal büyük harfli Oracle adlarını ve AND ile birleşen filtre listesini destekler. Quoted identifier ve daha karmaşık filtre ağacı bu kapsamda yoktur. Desteklenmeyen girdiler sessizce dönüştürülmez.

Kolonların nullable ve unique özellikleri şimdilik profil beyanıdır. Gerçek constraint, trigger ve sequence bilgisi Oracle adaptörü yazıldığında denetlenecek. Statik doğrulama sonucu hedefe yükleme yetkisi değildir.

## Bağımlılık ve çalışma ortamı

| Bileşen | Kullanılan sürüm |
| --- | --- |
| Derleme ve test JDK | Eclipse Temurin 21.0.11 |
| Maven | 3.9.16 |
| Maven Wrapper | 3.3.4 |
| Jackson BOM | 2.23.0 |
| JSON Schema validator | networknt 1.5.9 |
| JUnit | 5.13.4 |
| Oracle JDBC, yalnız smoke profili | ojdbc17 23.26.4.0.0 |

Java runtime dahil son kullanıcı dağıtımı henüz üretilmedi. Şimdiki derleme JDK gerektirir. Temurin runtime dağıtımı ilerleyen paketleme görevinde kendi lisans ve NOTICE dosyalarıyla yapılacaktır. Maven Wrapper'ın üçüncü taraf lisans başlıkları korunmuştur.

Jackson 2.20.1 için OSV kayıtları bulunduğundan 2.23.0 seçildi. 2026-11-14 tarihli OSV sorgusunda jackson-databind 2.23.0, jackson-core 2.23.0, networknt 1.5.9 ve ojdbc17 23.26.4.0.0 için kayıt dönmedi. Bu sonuç bütün bağımlılık ağacı veya gelecekteki açıklar için güvenlik garantisi değildir.

Kaynaklar: [Oracle JDBC uyumluluk matrisi](https://docs.oracle.com/en/database/oracle/oracle-database/26/jjdbc/JDBC-getting-started.html), [Maven Central](https://repo.maven.apache.org/maven2/), [OSV](https://osv.dev/).

## Doğrulama kapsamı

Profil testlerinde önce eksik davranışlar nedeniyle başarısızlık görüldü, sonra uygulama eklendi. Bozuk UTF-8'in filtre değerini sessizce değiştirdiği senaryo ayrıca başarısız testle gösterildi ve düzeltildi.

Bağımsız kod incelemesinde eşdeğer tarih gösterimlerinin farklı anahtar üretmesi ve boş RAW değerinin dolu anahtar kabul edilmesi bulundu. Her iki bulgu başarısız regresyon testleriyle doğrulandı ve düzeltildi. Saat dilimli değerlerde eşit UTC anı karşılaştırılırken offset bilgisi korundu.

Gerçek Oracle testinde oturum açma, yalnız koşuma ait ODT_TEST_ tablosu oluşturma, insert rollback ve tablonun tamamen kaldırılması kontrol edildi. Test hedefi Oracle 19 olarak görüldü. Mevcut iş tablolarına yazılmadı.

Son doğrulama komutu `./mvnw.cmd -B -Poracle-smoke clean verify` oldu. Java 21 altında 36 birim testi ve 1 gerçek Oracle testi başarılı tamamlandı. Bu sonuç yalnız 2026-11-14 tarihli mevcut iskelet ve profil kapsamına aittir.

Metadata keşfi, şifreli paket üretimi, çatışma analizi, ID üretimi ve gerçek veri aktarımı bu testlerin kapsamı dışındadır.
