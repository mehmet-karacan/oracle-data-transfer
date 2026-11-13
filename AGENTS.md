# Oracle Data Transfer çalışma kuralları

Author: Mehmet KARACAN
Date: 2026-11-14

DOC-STD-001 standardını uygula. Yerel ortak kurallar C:/innova/projeler/gpu-ai-skills/docs/COMMON_AGENT_INSTRUCTIONS.md ve C:/innova/projeler/gpu-ai-skills/docs/PROJECT_DOCUMENTATION_STANDARD.md dosyalarındadır.

Yeni kaynak ve testlerin görevini sade Türkçeyle açıkla. Java açıklamalarında @author Mehmet KARACAN ve ilk yazım günü için Date kullan. Mevcut ilk yazım tarihini koru. Üçüncü taraf Maven Wrapper betiklerinin lisans ve sahiplik bilgilerini değiştirme.

.local/credentials.env yalnız operatör bilgisayarına aittir. İçeriğini loglama, commit etme veya rapora kopyalama. GitHub kimlik doğrulama bilgileri ile veri paketi şifreleme anahtarlarını ayır.

Kullanıcı bütün tasarım ve geliştirme maddelerinin tamamlanmasını istedi. Güncel kapsam ve kanıtlar docs/implementation-progress.md dosyasında izlenir. Uygulanmamış bileşenleri tamamlanmış gibi gösterme. Profilin tablo ve anahtar beyanları canlı metadata doğrulamasının yerine geçmez.

Her madde tamamlandığında ilgili testleri çalıştır. Commit mesajını Türkçe ASCII yaz ve commit sonrasında geliştirme dalını push et. Mevcut geliştirme dalında ilerle, main dalına otomatik merge yapma.

Kullanıcının izin verdiği veritabanı fixture'ları yalnız ODT_TEST_ önekli ve bu çalışma tarafından oluşturulduğu doğrulanan nesneleri kullanabilir. Mevcut iş tablolarını değiştirme. Ürün yükleme akışı hedefte DDL gerektirmez.
