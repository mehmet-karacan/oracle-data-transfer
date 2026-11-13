# Oracle Data Transfer

Author: Mehmet KARACAN
Date: 2026-11-14

Oracle Data Transfer, seçilen Oracle kayıtlarını ilişkileriyle birlikte şifreli taşımak için geliştirilmektedir. Hedefteki çakışmaları önceden göstermeyi ve yeni ID üretildiğinde gelen kayıtların bağlantılarını korumayı amaçlar.

İlk geliştirme kapsamı Java 21 proje iskeleti ve sürümlü aktarım profili doğrulamasıdır. Veritabanına bağlanma, şifreleme ve veri yükleme henüz uygulanmamıştır.

## Repo bilgileri

- GitHub: [mehmet-karacan/oracle-data-transfer](https://github.com/mehmet-karacan/oracle-data-transfer)
- GitHub user: `mehmet-karacan`
- Git author: `Mehmet KARACAN`
- Git email: `karacan.mehmet@hotmail.com`
- Kimlik doğrulama: HTTPS ve Git Credential Manager

GitHub token veya özel anahtar repo içinde saklanmaz. Kimlik bilgileri Windows kimlik bilgisi deposunda yönetilir. Bu kimlik doğrulama, ileride uygulanacak veri paketi şifreleme anahtarlarından ayrıdır.
