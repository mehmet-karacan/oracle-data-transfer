# Oracle Data Transfer taşınabilir paket

Author: Mehmet KARACAN
Date: 2026-11-14

Bu geliştirme paketi Windows x64 içindir. Klasörü tamamen açın ve bir komut penceresinde `odt.cmd --help` çalıştırın. Başlatıcı yalnız bu paketteki Java çalışma zamanını kullanır. Sistem Java kurulumu ve hedef sunucuya uygulama kurulumu gerekmez.

Başlatıcı etkin konsolu geçici olarak UTF-8 kod sayfasına geçirir. Normal çıkışta önceki aktif kod sayfasını geri yükler. Kalıcı kullanıcı veya sistem Java ayarları değiştirilmez.

Operatör ayarı örneği examples/operator.example.json içindedir. Bağlantı parolalarını JSON dosyasına yazmayın. Anahtar depolarını, aktarım paketlerini ve çalışma klasörünü dağıtım klasöründen ayrı tutun. Ayrıntılar docs/operations/operator-guide.md ve key-management.md dosyalarındadır.

manifest.json bütün teslim dosyalarının SHA-256 özetini ve gerçek runtime sürümünü içerir. metadata/bom.json uygulamanın Maven runtime bağımlılıklarını CycloneDX biçiminde listeler. Java modüllerinin lisansları runtime/legal, üretici bildirimi runtime/NOTICE içindedir. Bağımlılık JAR dosyalarının lisans ve bildirimleri değiştirilmeden korunur.

Paket henüz son kabulü tamamlanmış sürüm adayı değildir. Desteklenmeyen işletim sistemi veya mimaride çalıştığı varsayılmaz. SQL*Plus ve SQLcl paketle dağıtılmaz. Bu modlar operatörün güvenilir yerel istemci yolunu açıkça ister.
