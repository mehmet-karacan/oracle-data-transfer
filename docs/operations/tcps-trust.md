# Oracle Data Transfer TCPS güven deposu

Author: Mehmet KARACAN
Date: 2026-11-16

Bu belge JDBC, SQL*Plus ve SQLcl yolunda özel kurum sertifikasına güven vermeyi açıklar. Gerçek Oracle TCPS uç noktası DBA hazırlığını bekler. Yerel TLS testi bu ortam kabulünün yerine geçmez. Karşılıklı TLS desteği tamamlanmadı.

## Operatör ayarı

[TCPS örneği](../../examples/operator-tcps.example.json) kaynak ve hedef için ayrı güven deposu gösterir. tls alanı isteğe bağlıdır. Yoksa TCPS sürücünün mevcut varsayılan güven yolunu kullanır. Varsa yalnız o bağlantı için verilen dosya kullanılır. TCP bağlantısına tls eklenmesi reddedilir. tls null değeri geçerli değildir.

| Alan | Anlamı |
| --- | --- |
| trustStore | Güven sertifikalarını içeren yerel dosya. Göreli yol operatör ayar dosyasına göre çözülür |
| trustStoreType | Tam olarak JKS veya PKCS12 |
| passwordRef | secretEnvironment eşlemesinden veya gizli konsol girişinden çözülen parola referansı |

Parolanın kendisi JSON'a yazılmaz. Depo en fazla 16 MiB ve 256 girdi olabilir. En az bir X.509 güven sertifikası gerekir. Özel anahtar içeren depo reddedilir. Bu alan istemci kimlik anahtarı değildir. Boş, eksik, yanlış parolalı veya geçersiz depo ile bağlantıya devam edilmez. Sır dizisi ve dosya tamponu yükleme sonrasında temizlenir. JVM veya güvenlik sağlayıcısının iç belleğini tamamen sıfırlama garantisi verilmez.

Uygulama JVM genel SSL ayarını, varsayılan SSLContext'i veya paket cacerts dosyasını değiştirmez. Kaynak ve hedef farklı güven depolarıyla çalışabilir. Sunucu kimliği eşlemesi açık kalır. Oracle'ın [OracleDataSource SSLContext sözleşmesi](https://docs.oracle.com/en/database/oracle/oracle-database/21/jajdb/oracle/jdbc/datasource/impl/OracleDataSource.html#setSSLContext(javax.net.ssl.SSLContext)) bağlantıya özel sertifika bağlamını tanımlar.

## Destek sınırı

JDBC bağlantısında yalnız verilen sertifikalarla SSLContext oluşturulur. SQL*Plus ve SQLcl bağlantısında aynı depodan yalnız sertifika içeren auto-login-only wallet üretilir. Operatörün ayrıca wallet yolu vermesi gerekmez. Native apply depoyu paket anahtarları, workspace ve ID tahsisi öncesinde doğrular. Kanal açılırken depo yeniden doğrulanır ve cwallet.sso yalnız istemciye özel erişimli klasöre yazılır. Dosya DB parolası veya istemci özel anahtarı içermez. Kalıcı işletim sistemi güven deposu değiştirilmez.

Oracle PKI 23.26.4.0.0 uygulama paketinin bağımlılığıdır. Hedef Oracle ortamına kurulmaz. Oracle'ın [SSO sağlayıcısı belgesi](https://docs.oracle.com/en/database/oracle/oracle-database/26/jjdbc/client-side-security.html) ve [19c bağlantı tanımı belgesi](https://docs.oracle.com/en/database/oracle/oracle-database/19/netag/configuring-naming-methods.html) kullanılan wallet biçimini ve WALLET_LOCATION sözleşmesini açıklar. Üretilen wallet çalışma klasöründe kalabilir ve yalnız açık sertifikaları taşır. Şifreli aktarım günlüğünün temizliği bu dosyanın otomatik silinmesi anlamına gelmez.

TCP native oturumunda mevcut Oracle ağ şifrelemesi zorunlu kalır. TCPS oturumunda TLS kullanılır. Sunucu DN eşlemesi açık kalır. Wallet'tan DB kimliği alma seçeneği etkinleştirilmez. Bu yol tek yönlü TLS içindir. İstemci sertifikası isteyen ortama karşılıklı TLS desteği varmış gibi bağlantı kurulmaz.

render-sql dosyasının elle yürütülmesi istemci bağlantısını kurmaz. Operatör native istemcinin güven ve wallet koşullarını ayrıca sağlamalıdır. JDBC güven deposu ayarı bu açık dosyaya parola veya özel anahtar olarak yazılmaz.

## Mevcut kanıt

OperatorConfigTest eski JSON'u, isteğe bağlı TLS alanını, göreli yolu, ham parola reddini, tip doğrulamasını ve eksik depoda native erken reddi sınar. OracleTlsConnectionTest gerçek loopback SSLServerSocket ile gerçek Oracle JDBC sürücüsünü karşılaştırır. Doğru özel güvenle TLS el sıkışması gerçekleşir. Yanlış güven reddedilir. Kaynak ve hedef güveni birbirine veya JVM varsayılanına taşınmaz. Yanlış parola, boş veya özel anahtarlı depo ve boyut aşımı ağ bağlantısı kurulmadan reddedilir. Üretilen SSO ayrı KeyStore ile okunur. Aynı sertifikanın farklı alias altında tekrarları tek sertifikaya iner. Seçilen farklı sertifikalar korunur.

SqlClientTlsIT gerçek SQL*Plus 19.33 ve SQLcl 26.2 süreçlerini kullanır. Her istemci JKS ve PKCS12 depolarında doğru ve yanlış güveni ayırır. Çalışma yolunda boşluk ve Türkçe karakter vardır. Eksik depoda DB sırrı istenmez, istemci klasörü ve ağ bağlantısı oluşturulmaz. Bu hedefli kanıt sonrasında geniş regresyon ve yeni paket kabulü ayrıca çalıştırılır.

Yerel sunucu Oracle protokolü uygulamaz. Bu nedenle testte Oracle bağlantısının başarılı olması beklenmez. Gerçek uç noktada geçerli güven, yanlış güven, yanlış sunucu kimliği ve gerekiyorsa istemci kimliği ayrıca doğrulanmalıdır. Sonraki kaynaklardan üretilen artifact için testler yeniden değerlendirilir.
