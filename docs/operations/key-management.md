# Paket anahtarlarının yönetimi

Author: Mehmet KARACAN
Date: 2026-11-14

Oracle Data Transfer paketlerinin alıcı ve gönderen anahtarlarını operatör bilgisayarında yönetir. Mevcut uygulama PKCS12 dosyasını okuyabilir. Bu rehberdeki keytool komutları operatör tarafından çalıştırılır. Uygulamanın anahtar yönetimi CLI akışı henüz hazırlanmadı. Hedef Oracle'a anahtar veya yazılım kurulmaz.

## Roller ve güven

Paket alıcısı ve göndereni için farklı RSA 3072 anahtar çiftleri kullanın. Yazıcı aynı RSA anahtarının iki rolde kullanılmasını reddeder. GitHub token, Oracle parolası ve paket anahtarları birbirinden bağımsızdır.

Alias biçimi `recipient.<id>`, `signing.<id>` veya `trusted.<id>` olur. Kimlik küçük harf, rakam, alt çizgi ve kısa çizgiden oluşur. Kimliği yenilemede tekrar kullanmayın. Header'da görülebildiği için tablo, müşteri veya kişi adını kimlik olarak kullanmayın. Örnek kimlikler `r202611` ve `s202611` olur.

`recipient` girdisi açık sertifika veya yerel alıcıya ait özel anahtar girdisi olabilir. `signing` özel anahtar gerektirir. `trusted` yalnız açık sertifika kabul eder. Bir signing girdisi bulunması aynı kimliği trusted yapmaz. Sertifika süresi, oluşturulma zamanı veya dış CA zinciri üzerinden otomatik güven kararı verilmez. Yerel açık anahtar kaydı güvenin kaynağıdır.

## Oluşturma ve sertifika alışverişi

Java 21 keytool kullanın. Her komutta `-keystore` yolunu açıkça belirtin. Aşağıdaki örneklerde parola komut satırına eklenmez, keytool sorunca girilir. PKCS12 anahtar parolasını depo parolasıyla aynı tutun. Özel anahtar dosyasını yalnız operatör hesabı ve gerekli sistem hesabının erişebildiği yerel klasörde saklayın.

Alıcı kendi bilgisayarında anahtarını oluşturur ve yalnız açık sertifikasını dışarı verir:

```powershell
keytool -genkeypair -alias recipient.r202611 -keyalg RSA -keysize 3072 -sigalg SHA256withRSA -dname "CN=ODT Recipient R202611" -validity 3650 -storetype PKCS12 -keystore .local/recipient.p12
keytool -exportcert -rfc -alias recipient.r202611 -keystore .local/recipient.p12 -file recipient-r202611.cer
```

Gönderen kendi bilgisayarında ayrı imza anahtarı oluşturur:

```powershell
keytool -genkeypair -alias signing.s202611 -keyalg RSA -keysize 3072 -sigalg SHA256withRSA -dname "CN=ODT Sender S202611" -validity 3650 -storetype PKCS12 -keystore .local/sender.p12
keytool -exportcert -rfc -alias signing.s202611 -keystore .local/sender.p12 -file sender-s202611.cer
```

İki taraf açık sertifikaların SHA-256 parmak izlerini ayrı ve güvenilir bir kanaldan karşılaştırır. Sertifikanın yalnız dosya adını doğrulamak yeterli değildir. Özel `.p12` dosyası paylaşılmaz. Sertifikayı incelemek için:

```powershell
keytool -printcert -file recipient-r202611.cer
keytool -printcert -file sender-s202611.cer
```

Parmak izi doğrulandıktan sonra gönderen alıcıyı, alıcı da göndereni kendi deposuna ekler:

```powershell
keytool -importcert -alias recipient.r202611 -file recipient-r202611.cer -storetype PKCS12 -keystore .local/sender.p12
keytool -importcert -alias trusted.s202611 -file sender-s202611.cer -storetype PKCS12 -keystore .local/recipient.p12
```

Bu komutlar mevcut alias üzerine yeni anahtar yazmak için kullanılmaz. İçeri aktarma sırasında gösterilen sertifikayı ve parmak izini kontrol edin. Keytool komutlarının seçenekleri [Java 21 keytool belgesinde](https://docs.oracle.com/en/java/javase/21/docs/specs/man/keytool.html) açıklanır.

## Yenileme, yedek ve kayıp

Yeni alıcı veya gönderen için yeni kimlik ve yeni anahtar çifti oluşturun. Yeni açık sertifikaları aynı parmak izi doğrulamasıyla dağıtın. Sonraki dışa aktarımlarda yeni alıcı ve yeni imzalayıcı seçilir. Eski alıcının özel anahtarı ve eski gönderenin trusted sertifikası, eski paketlere ihtiyaç olduğu sürece güvenli biçimde korunur. Yeni alias eklenmesinin eski paketi açmayı bozmadığı gerçek PKCS12 ile test edilir.

PKCS12 dosyasının korumalı yedeğini ve parolasının erişim sürecini kurumun gizli bilgi saklama düzeninde tutun. Yedeğin yalnız dosya olarak varlığını değil, test paketini açabildiğini doğrulayın. Depo parolası değiştirmek RSA anahtarını yenilemez. `.p12`, özel anahtar ve parolalar Git'e girmez.

Alıcı özel anahtarı veya onu açan parola kaybolursa yeni bir anahtar üretmek eski paketi açmaz. Açık sertifika tek başına kurtarma sağlayamaz. Testte eski alıcının özel girdisi kaldırıldığında eski paket reddedilir. Yeni alıcının anahtarı bu paketin yerine kullanılmaz.

Gönderenin özel anahtarını kaybetmek yeni imza üretimini engeller. Eski paketler için alıcı özel anahtarı ve eski gönderenin trusted açık anahtarı yeterlidir. Eski gönderenin güvenini kaldırmak o anahtarın imzaladığı bütün paketleri engeller. Paket zamanına göre otomatik güven istisnası yoktur.

Alıcı özel anahtarı açığa çıktıysa o anahtarla korunmuş eski paketler erişilebilir kabul edilmelidir. Yeni anahtar eski dosyaları kendiliğinden yeniden şifrelemez. Mevcut sürümde yeni alıcı için yeniden dışa aktarım gerekir. Yerel kurtarma günlüğü için ayrı operatör anahtarı, journal maddesinde bağlanacaktır.

## API yaşam süresi

`Pkcs12KeyProvider` parolanın kopyasını kullanıp temizler. Çağıran özgün `char[]` dizisini temizlemelidir. Paket okunurken anahtar sağlayıcı açık kalır. `VerifiedPackage.close` sağlayıcıyı kapatmaz. İş bitince her iki kaynak da kapatılır. JVM'nin tüm bellek kopyalarının sıfırlanması garanti edilmez.
