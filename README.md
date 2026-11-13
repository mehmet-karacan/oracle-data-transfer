# Oracle Data Transfer

Author: Mehmet KARACAN
Date: 2026-11-14

Oracle Data Transfer, seçilen Oracle kayıtlarını ilişkileriyle birlikte şifreli taşımak için geliştirilmektedir. Hedefteki çakışmaları önceden göstermeyi ve yeni ID üretildiğinde gelen kayıtların bağlantılarını korumayı amaçlar.

Java 21 proje iskeleti, sürümlü JSON aktarım profili, profil doğrulayıcı ve tipli kayıt anahtarları uygulanmıştır. Oracle bağlantısı ayrı bir testle doğrulanır. Ürün seviyesinde metadata keşfi, şifreleme ve veri yükleme henüz uygulanmamıştır.

## Derleme ve test

Java 21 kullanın. Maven Wrapper gereken Maven sürümünü indirir. İlk çalıştırmada bağımlılık depolarına erişim gerekir.

```powershell
.\mvnw.cmd test
.\mvnw.cmd verify
```

Oracle testi varsayılan çalışmada kapalıdır. Yerel kimlik dosyası hazır olduğunda açıkça etkinleştirilir:

```powershell
.\mvnw.cmd -Poracle-smoke verify
```

Bu test yalnız kendi oluşturduğu rastgele `ODT_TEST_` tablosuna yazıp rollback kontrolü yapar, sonra tabloyu kaldırır. Mevcut iş tablolarını kullanmaz. Test hesabının CREATE TABLE ve tablespace kotası bulunmalıdır. Kaynak koddaki ürün akışı hedefte kurulum gerektirmez.

## Aktarım profili

[Örnek profil](examples/order-subset.profile.json), `APP.ORDERS` tablosundan iki kayıt ve ilgili müşterileri seçer. Tablolar örnektir, test ortamında bu adlarla nesne oluşturulmaz. [Profil rehberi](docs/profile-format.md) alanları ve mevcut sınırları açıklar.

```java
var profile = new datatransfer.profile.ProfileLoader()
    .read(java.nio.file.Path.of("examples/order-subset.profile.json"));
```

Profildeki tablo, nullable ve unique beyanları henüz canlı Oracle metadata bilgisiyle karşılaştırılmaz. Bu aşamadaki geçerlilik sonucu veri yükleme izni değildir. Kütüphane iskeletidir, çalıştırılabilir aktarım CLI'si henüz yoktur.

## Tasarım ve ilerleme

- [Tasarım](docs/design/oracle-secili-veri-aktarimi-tasarim.md)
- [Geliştirme planı](docs/plans/oracle-secili-veri-aktarimi-gelistirme-plani.md)
- [İlk geliştirme durumu](docs/development-status.md)

## Repo bilgileri

- GitHub: [mehmet-karacan/oracle-data-transfer](https://github.com/mehmet-karacan/oracle-data-transfer)
- GitHub user: `mehmet-karacan`
- Git author: `Mehmet KARACAN`
- Git email: `karacan.mehmet@hotmail.com`
- Kimlik doğrulama: HTTPS ve Git Credential Manager

GitHub token veya özel anahtar repo içinde saklanmaz. Kimlik bilgileri Windows kimlik bilgisi deposunda yönetilir. Bu kimlik doğrulama, ileride uygulanacak veri paketi şifreleme anahtarlarından ayrıdır.

Kullanıcının elle gireceği token ve Oracle test bağlantısı `.local/credentials.env` dosyasındadır. Dosya Git dışında ve yalnız yereldedir. Uygulama profilinin içine token, parola veya bağlantı sırrı yazılmaz.
