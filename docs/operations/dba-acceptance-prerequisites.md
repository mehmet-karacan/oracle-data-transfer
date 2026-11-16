# Oracle Data Transfer DBA kabul hazırlığı

Author: Mehmet KARACAN
Date: 2026-11-16

Bu belge ayrı düşük yetkili hesap ve gerçek TCPS ortamı için beklenen hazırlığı tanımlar. Kullanıcı her iki hazırlığın henüz bulunmadığını ve DBA tarafından yapılacağını bildirdi. Bu belge hesap açmaz, grant çalıştırmaz veya ağ ve listener ayarı değiştirmez.

## Düşük yetkili hesap

- Oracle bağlantı adresi, port, service name ve hesap adı sağlanmalı.
- Hesap bağlantı açabilmeli. CREATE SESSION ile tablo veya başka nesne oluşturma yetkisi birbirinden ayrıdır.
- Test hesabında CREATE TABLE, CREATE ANY TABLE ve DDL yapabilen yönetici rolü bulunmamalı. Etkin yetkiler kabul sırasında yalnız okuma sorgularıyla kaydedilir.
- Yalıtılmış ODT_TEST_ fixture tablolarında okuma ve gereken INSERT veya UPDATE hakları olmalı. Yeni ID senaryosunun kullanacağı mevcut sequence için gerekli erişim sağlanmalı.
- Test nesnelerinin sahibi, izin verilen tablolar, sequence ve ilişkiler DBA ile kesinleştirilmeli. Kurulum yetkisi test hesabına aktarılmamalı. Ürün hedefte tablo veya yardımcı nesne kurmadan çalışmalı.
- Kabul aynı hesapla metadata, seçili kayıt, ilişkili kayıt, çakışma kararı, yeni ID ve FK eşlemesi ile hedef bağımsız kontrolünü içermeli. Yetkili hesabı SELECT çağrılarıyla sınırlayan test sarmalayıcısı bu kabulün yerine sayılmaz.

Hesap hazır olduğunda bilgiler yalnız yerel ve ignore edilen `.local/acceptance.env` dosyasındaki NOCREATE alanlarına girilir. Parolalar Git'e veya rapora yazılmaz. Fixture sahipliği ve izinleri netleşmeden mevcut iş tabloları deneme için kullanılmaz.

## Gerçek TCPS uç noktası

- TCPS host, port, service name, hesap ve geçerli bağlantı için beklenen sunucu adı sağlanmalı.
- Sunucu sertifikası ve CA zinciri incelenebilir olmalı. Güven deposu yalnız X509 güven sertifikalarını içeren JKS veya PKCS12 olabilir.
- Güven deposu dosyası operatör bilgisayarında tutulur. Parolası yerel sır eşlemesiyle çözülür. Sunucu özel anahtarı veya CA özel anahtarı operatöre verilmez.
- Bu aşamanın ürün yolu sunucu sertifikasını doğrulayan tek yönlü TLS içindir. Uç nokta istemci özel anahtarı veya karşılıklı TLS gerektiriyorsa bu gereksinim ayrıca belirtilmeli. Doğrulanmamış mTLS desteği varmış gibi kabul yapılmaz.
- JDBC, SQL*Plus ve SQLcl ile gerçek Oracle bağlantısı, yanlış güvenin reddi ve yanlış sunucu kimliğinin reddi doğrulanmalı. DN eşlemesi veya sertifika denetimi test için kapatılmaz.

TCPS bilgileri yalnız `.local/acceptance.env` dosyasındaki ilgili alanlara girilir. Yeni native uygulama aynı JKS veya PKCS12 deposundan sertifika içeren geçici wallet üretir. Ayrı TCPS_WALLET_PATH alanı bu tek yönlü TLS yolu için zorunlu değildir. Bu alanın doldurulması tek başına mTLS desteği sağlamaz.

Yerel loopback TLS testleri sürücü ve istemci güven ayarının aktarıldığını gösterir. Oracle oturumu, listener ve sunucu sertifikası kabulü gerçek uç noktada ayrıca yapılır.

## Kalan veritabanı ortam incelemesi

Hacim kabulünde mevcut ortamda görülen ORA-08177 ve ORA-01555 sonuçları [sayısal yazım](scalar-isolation.md) ve [LOB incelemesinde](lob-isolation.md) kayıtlıdır. DBA incelemesi uygulanmış RU ve patch envanterini, undo ve LOB koşullarını ve güvenilir tekrar deneyini içermeli. Belgelenmemiş bir patch çözüm diye önerilmez. Ürün isolation seviyesi, işlem bütünlüğü veya ara commit davranışı yalnız testi geçirmek için değiştirilmez.

Bu hazırlıklar tamamlanmadan düşük yetki, gerçek TCPS veya hacim kabulü geçmiş sayılmaz. Diğer geliştirme ve yerel kontroller bağımsız yürütülebilir.
