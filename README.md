# Oracle Data Transfer

Author: Mehmet KARACAN
Date: 2026-11-14

Oracle Data Transfer, seçilen Oracle kayıtlarını ilişkileriyle birlikte şifreli taşımak için geliştirilmektedir. Hedefteki çakışmaları önceden göstermeyi ve yeni ID üretildiğinde gelen kayıtların bağlantılarını korumayı amaçlar.

Java 21 proje iskeleti, sürümlü JSON aktarım profili, tipli kayıt anahtarları, Oracle metadata keşfi ve aynı SCN üzerinden ilişkili kayıt seçimi uygulanmıştır. Kayıpsız skaler ve LOB kodlama, tipli NDJSON, maskeleme ve payload boyut kontrolleri vardır. İmzalı ve şifreli `.odtp` paketleri üretilebilir ve bütün içerikleri yükleme öncesinde doğrulanabilir. Hedef karşılaştırması ve veri yükleme geliştirmeleri devam etmektedir.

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

## Aktarım profili

[Örnek profil](examples/order-subset.profile.json), `APP.ORDERS` tablosundan iki kayıt ve ilgili müşterileri seçer. Tablolar örnektir, test ortamında bu adlarla nesne oluşturulmaz. [Profil rehberi](docs/profile-format.md) alanları ve mevcut sınırları açıklar.

```java
var profile = new datatransfer.profile.ProfileLoader()
    .read(java.nio.file.Path.of("examples/order-subset.profile.json"));
```

`ProfileLoader` statik doğrulama yapar. `OracleMetadataReader` ve `OracleCapabilities` canlı metadata doğrulamasını sağlar. Başarılı metadata kontrolü tek başına veri yükleme izni değildir. Çalıştırılabilir aktarım CLI'si henüz yoktur. Bağlantı ve destek sınırları [metadata rehberinde](docs/oracle-metadata.md) açıklanır.

## Tasarım ve ilerleme

- [Tasarım](docs/design/oracle-secili-veri-aktarimi-tasarim.md)
- [Geliştirme planı](docs/plans/oracle-secili-veri-aktarimi-gelistirme-plani.md)
- [İlk geliştirme durumu](docs/development-status.md)
- [Güncel uygulama ilerlemesi](docs/implementation-progress.md)
- [Tutarlı kayıt seçimi](docs/selection.md)
- [Tipli veri ve maskeleme](docs/payload-format.md)
- [Şifreli paket sözleşmesi](docs/package-format.md)
- [Paket anahtarlarının yönetimi](docs/operations/key-management.md)

## Repo bilgileri

- GitHub: [mehmet-karacan/oracle-data-transfer](https://github.com/mehmet-karacan/oracle-data-transfer)
- GitHub user: `mehmet-karacan`
- Git author: `Mehmet KARACAN`
- Git email: `karacan.mehmet@hotmail.com`
- Kimlik doğrulama: HTTPS ve Git Credential Manager

GitHub token veya özel anahtar repo içinde saklanmaz. Kimlik bilgileri Windows kimlik bilgisi deposunda yönetilir. Bu kimlik doğrulama, ileride uygulanacak veri paketi şifreleme anahtarlarından ayrıdır.

Kullanıcının elle gireceği token ve Oracle test bağlantısı `.local/credentials.env` dosyasındadır. Dosya Git dışında ve yalnız yereldedir. Uygulama profilinin içine token, parola veya bağlantı sırrı yazılmaz.
