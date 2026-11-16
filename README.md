# Oracle Data Transfer

Author: Mehmet KARACAN
Date: 2026-11-14

Oracle Data Transfer, seçilen Oracle kayıtlarını ilişkileriyle birlikte şifreli taşımak için geliştirilmektedir. Hedefteki çakışmaları önceden göstermeyi ve yeni ID üretildiğinde gelen kayıtların bağlantılarını korumayı amaçlar.

Sürümlü JSON aktarım profili, tipli kayıt anahtarları, Oracle metadata keşfi ve aynı SCN üzerinden ilişkili kayıt seçimi uygulanmıştır. Kayıpsız skaler ve LOB kodlama, tipli NDJSON, maskeleme ve payload boyut kontrolleri vardır. İmzalı ve şifreli `.odtp` paketleri üretilebilir ve bütün içerikleri yükleme öncesinde doğrulanabilir. Hedef çakışmalarını önizleme, kayıt bazında karar, yeni ID eşlemesi, JDBC uygulama ve gözetimli SQL*Plus ile SQLcl yolları mevcuttur.

Operatör komutları ve Java runtime içeren Windows geliştirme paketi [operatör rehberinde](docs/operations/operator-guide.md) açıklanır. Son sürüm kabulü açık kalır. Ayrı CREATE yetkisiz hesap, gerçek Oracle TCPS ve tam hacim koşulları [kabul durumunda](docs/operations/acceptance-status.md) izlenir. Bu geliştirme dağıtımı sürüm adayı olarak sunulmaz.

## Derleme ve test

Java 21 kullanın. Maven Wrapper gereken Maven sürümünü indirir. İlk çalıştırmada bağımlılık depolarına erişim gerekir.

```powershell
.\mvnw.cmd test
.\mvnw.cmd verify
```

Oracle testi varsayılan çalışmada kapalıdır. Yerel kimlik dosyası hazır olduğunda açıkça etkinleştirilir:

```powershell
.\mvnw.cmd -Poracle-it verify
```

Bu testler yalnız kendi oluşturduğu rastgele `ODT_TEST_` nesnelerini kullanır ve sonunda kaldırır. Mevcut iş tablolarını kullanmaz. Fixture hesabının CREATE TABLE, CREATE SEQUENCE, CREATE TRIGGER yetkileri ve tablespace kotası bulunmalıdır. Metadata ürün kodu yalnız SELECT çalıştırır ve hedefte nesne kurmaz. `oracle-smoke` eski profil adı da aynı entegrasyon testlerini etkinleştirir.

Gerçek SQL*Plus ve SQLcl testleri ayrıca `-Psqlclient-it` profiliyle çalıştırılır. İstemci yolları yerel `.local/tools/clients.json` dosyasında tanımlanır. Oracle ve native geniş koşumlar ayrı çalıştırılır. İki profili aynı çağrıya eklemek bütün testlerin çalıştığı anlamına gelmez.

## Operatör kullanımı

[Operatör ayarı](examples/operator.example.json) bağlantı ve sır referanslarını, [TCPS örneği](examples/operator-tcps.example.json) kaynak ve hedefin ayrı güven depolarını gösterir. Parola JSON içine yazılmaz. [TCPS rehberi](docs/operations/tcps-trust.md) özel JKS ve PKCS12 güvenini, JDBC bağlamını ve native wallet üretimini açıklar.

[Taşınabilir dağıtım rehberindeki](docs/operations/portable-distribution.md) Windows paketini açtıktan sonra `odt.cmd --help` çalıştırılır. Aktarım akışı export, verify, preview, report, decide ve somut plan özetiyle apply adımlarından oluşur. Native apply seçimi mevcut güvenilir SQL istemcisini operatör bilgisayarında başlatır. Hedefe yardımcı uygulama veya tablo kurulmaz. Açık SQL dosyası çıkarma ve elle commit davranışı [SQL istemcisi rehberinde](docs/operations/sql-client-mode.md) açıklanır.

## Aktarım profili

[Örnek profil](examples/order-subset.profile.json), `APP.ORDERS` tablosundan iki kayıt ve ilgili müşterileri seçer. Tablolar örnektir, test ortamında bu adlarla nesne oluşturulmaz. [Profil rehberi](docs/profile-format.md) alanları ve mevcut sınırları açıklar.

```java
var profile = new datatransfer.profile.ProfileLoader()
    .read(java.nio.file.Path.of("examples/order-subset.profile.json"));
```

`ProfileLoader` statik doğrulama yapar. `OracleMetadataReader` ve `OracleCapabilities` canlı metadata doğrulamasını sağlar. Başarılı metadata kontrolü tek başına veri yükleme izni değildir. Operatör CLI'si profil doğrulamasını metadata, önizleme ve açık plan onayıyla birleştirir. Bağlantı ve destek sınırları [metadata rehberinde](docs/oracle-metadata.md) açıklanır.

## Tasarım ve ilerleme

- [Tasarım](docs/design/oracle-secili-veri-aktarimi-tasarim.md)
- [Geliştirme planı](docs/plans/oracle-secili-veri-aktarimi-gelistirme-plani.md)
- [İlk geliştirme durumu](docs/development-status.md)
- [Güncel uygulama ilerlemesi](docs/implementation-progress.md)
- [Tutarlı kayıt seçimi](docs/selection.md)
- [Tipli veri ve maskeleme](docs/payload-format.md)
- [Şifreli paket sözleşmesi](docs/package-format.md)
- [Paket anahtarlarının yönetimi](docs/operations/key-management.md)
- [DBA kabul hazırlığı](docs/operations/dba-acceptance-prerequisites.md)

## Repo bilgileri

- GitHub: [mehmet-karacan/oracle-data-transfer](https://github.com/mehmet-karacan/oracle-data-transfer)
- GitHub user: `mehmet-karacan`
- Git author: `Mehmet KARACAN`
- Git email: `karacan.mehmet@hotmail.com`
- Kimlik doğrulama: HTTPS ve Git Credential Manager

GitHub token veya özel anahtar repo içinde saklanmaz. Kimlik bilgileri Windows kimlik bilgisi deposunda yönetilir. Bu kimlik doğrulama veri paketi şifreleme anahtarlarından ayrıdır.

Kullanıcının elle gireceği token ve Oracle test bağlantısı `.local/credentials.env` dosyasındadır. Dosya Git dışında ve yalnız yereldedir. Uygulama profilinin içine token, parola veya bağlantı sırrı yazılmaz.
