# Oracle Data Transfer native TCPS güveni uygulama planı

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox tracking.

Author: Mehmet KARACAN
Date: 2026-11-16

**Goal:** SQL*Plus ve SQLcl bağlantılarında operatörün JKS veya PKCS12 güven deposunu kullanmak.

**Architecture:** JDBC ile aynı sınırlı ve yalnız sertifika kabul eden depo okuyucusu kullanılır. Oracle PKI kitaplığı bu sertifikalardan bellekte auto-login-only wallet oluşturur. Yalnız cwallet.sso istemciye özel erişimli çalışma klasörüne yazılır. DB parolası mevcut stdin kanalında kalır. Kullanıcıdan ikinci bir wallet veya yeni JSON alanı istenmez.

**Tech Stack:** Java 21, oraclepki 23.26.4.0.0, ojdbc17 23.26.4.0.0, SQL*Plus 19.33, SQLcl 26.2.

**Spec:** docs/plans/oracle-secili-veri-aktarimi-gelistirme-plani.md bağlantı güveni ve operatör bilgisayarındaki native istemci akışı. JDBC alt bileşeni docs/superpowers/plans/2026-11-16-tcps-trust-store.md içinde tanımlıdır.

## Global Constraints

- Sunucu DN eşlemesi açık kalır. Varsayılan güvene sessiz geçiş yapılmaz.
- Kaynak depo en fazla 16 MiB ve 256 X509 sertifikası taşır. Özel anahtar, SEPS sırrı veya boş depo kabul edilmez.
- Wallet yalnız seçilen sertifikaları taşır. Parola, istemci özel anahtarı veya veritabanı kimliği içermez.
- Parola argv veya Java başlangıç ayarına konmaz. Genel JVM güven ayarı, sqlnet.ora ve cacerts değiştirilmez.
- Native apply özel güven ayarını paket anahtarları, çalışma klasörü ve ID tahsisi öncesinde doğrular.
- TCP native ağ şifreleme davranışı korunur. TCPS için TLS kullanılır.
- Yerel TLS el sıkışması gerçek Oracle TCPS kabulünün yerine geçmez. DBA uç noktası ve düşük yetki kabulü açık kalır.
- İlk kaynak tarihleri korunur. Yeni açıklamalar DOC-STD-001 biçimindedir. Son madde tamamlandığında commit ve push Türkçe ASCII mesajla yapılır.

## Review Focus

- Wallet'a varsayılan CA veya özel anahtar eklenmesi.
- Boşluk ve Türkçe karakter içeren çalışma yolunun connect komutunu bozması.
- Yanlış güven deposunda gerçek istemcinin varsayılan güvene dönmesi.
- Yapılandırma veya wallet hatasında DB parolasının erken çözülmesi ve ID tüketilmesi.
- Yeni bağımlılığın dağıtım envanteri ve lisans kayıtlarından eksik kalması.

## Görev 1: Aynı güven deposundan native wallet

**Files:** pom.xml, oracle/OracleTlsContext.java, sqlclient/SqlClientChannel.java, cli/TransferCommands.java. Testler oracle/OracleTlsConnectionTest.java, cli/OperatorConfigTest.java ve yeni sqlclient/SqlClientTlsIT.java içinde olur.

**Interfaces:** OracleTlsContext public olur. create mevcut paket arayüzünü korur. public validate(TlsProfile, CredentialProvider) yalnız depoyu doğrular. public nativeWallet(TlsProfile, CredentialProvider) yalnız sertifikaları içeren SSO baytlarını döndürür. Okuma sınırları tek yardımcıda kalır. SqlClientChannel kendi özel klasörüne CREATE_NEW ile cwallet.sso yazar. SQL*Plus ve SQLcl için SECURITY bölümünde WALLET_LOCATION ve SSL_SERVER_DN_MATCH içeren tam Oracle bağlantı tanımı stdin üzerinden verilir.

- [x] Gerçek SQL*Plus ve SQLcl ile yerel TLS testini ekle. Doğru sertifikada el sıkışması, yanlış sertifikada ret bekle. Sunucu Oracle protokolü uygulamaz ve bağlantının sonunda IOException beklenir. Eski destek engeli nedeniyle doğru sertifika kontrolünün başarısızlığını gözle.
- [x] oraclepki bağımlılığını sabit sürümle ekle. Ortak depo doğrulamasını ayır. Sertifikaları OracleWallet.createSSO ve importCert ile aktar. Üretilen SSO dosyasını bağımsız KeyStore okumasıyla kontrol et.
- [x] Native kanala özel wallet dosyasını ve bağlantı tanımını bağla. Eksik veya bozuk depoda istemci ve workspace oluşturulmasın. TCP ayarı aynı kalsın.
- [x] CLI erken engelini depo doğrulamasına çevir. Mevcut hatalı giriş kontrolünü eksik depo davranışına göre koru.
- [x] Hedefli birim ve gerçek istemci testlerini çalıştır. Güven dosyası değişse bile üretilen wallet yalnız açıkça seçilmiş sertifikaları taşısın. Yerel kanıtın sınırını belgede belirt.
- [ ] Oracle ve native geniş regresyonları çalıştır. Bağımlılık lisansını ve yeni taşınabilir paket envanterini doğrula. NativeTlsRuntimeAcceptance ile paket runtime ve üretim JAR kaynaklarını zorunlu tutarak gerçek iki istemci güven kontrolünü tekrar çalıştır. Bağımsız inceleme ve son kabul kapılarını tamamla.

## Araştırma ve karar

Oracle'ın [JDBC güvenlik belgesi](https://docs.oracle.com/en/database/oracle/oracle-database/26/jjdbc/client-side-security.html) SSO sağlayıcısını, [19c bağlantı belgesi](https://docs.oracle.com/en/database/oracle/oracle-database/19/netag/configuring-naming-methods.html) SECURITY içindeki WALLET_LOCATION ve SSL_SERVER_DN_MATCH kullanımını tanımlar. Oracle'ın Maven Central POM'u oraclepki 23.26.4.0.0 için FUTC lisansı bildirir. Kitaplık operatör paketine dahildir. Hedef veritabanına kurulmaz.

Yerel araştırmada SSO KeyStore.load(null, null) yeni depo oluşturmadı. OracleWallet.createSSO ve importCert ardından getWalletArrayB(true) ile üretilen baytlar ayrı SSO KeyStore üzerinden bir sertifika olarak okundu. OracleWallet.getKeyStore üzerinde setCertificateEntry yapmak wallet nesnesine yansımadı. Ürün bu kopya üzerinden yazmaz. Bunlar araştırma kanıtıdır, ürün testi yerine sayılmaz.
