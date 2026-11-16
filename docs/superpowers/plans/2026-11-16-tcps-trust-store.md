# Oracle Data Transfer TCPS güven deposu uygulama planı

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox tracking.

Author: Mehmet KARACAN
Date: 2026-11-16

**Goal:** Operatörün özel kurum sertifikasını JVM veya paket güven deposunu değiştirmeden TCPS bağlantısına verebilmesi.

**Architecture:** ConnectionProfile isteğe bağlı TLS ayarı taşır. Operatör JSON'u yalnız dosya yolu, depo türü ve parola referansı içerir. JDK KeyStore ve TrustManagerFactory ile bağlantıya özel SSLContext oluşturulur. OracleDataSource bu bağlamı kullanır. Varsayılan TCP ve mevcut JSON belgeleri aynı kalır.

**Tech Stack:** Java 21, ojdbc17 23.26.4.0.0, JKS/PKCS12, mevcut Jackson ve JUnit.

**Spec:** docs/plans/oracle-secili-veri-aktarimi-gelistirme-plani.md görev 2 bağlantı TLS ayarı. Kanıt boşluğu docs/operations/implementation-audit.md içinde kayıtlıdır. Kullanıcı mevcut planın bütün maddelerine devam edilmesini yetkilendirmiştir. Bu ek, kabul kapsamını daraltmaz.

## Global Constraints

- TLS sunucu kimliği eşlemesi açık kalır. Güvenilmeyen sertifikayı kabul eden TrustManager eklenmez.
- Parola JSON, argv, JAVA_TOOL_OPTIONS veya hata metnine yazılmaz. JVM genel SSL ayarı ve paket cacerts dosyası değiştirilmez.
- Mevcut altı parametreli ConnectionProfile çağrıları korunur. tls alanı yoksa eski davranış geçerlidir. TCP ile özel TLS ayarı reddedilir.
- Gerçek Oracle TCPS endpoint kabulü, düşük yetki ve hacim kapıları açık kalır. Yerel TLS kontrolü gerçek Oracle bağlantısı diye sunulmaz.
- Yeni dosyalar DOC-STD-001 açıklamaları taşır. İlk tarihler korunur. Uygulama normal geliştirme dalında sürer.

## Review Focus

- Özel CA yerine yanlışlıkla varsayılan JVM güvenine dönülmesi.
- Kaynak ve hedef için farklı güven depolarının aynı JVM'de birbirini etkilemesi.
- Eksik veya yanlış parola ve bozuk dosyada ağ bağlantısına devam edilmesi.
- Eski JSON belgelerinin isteğe bağlı TLS alanı nedeniyle reddedilmesi.
- Native istemcinin desteklenmeyen özel güven ayarını sessizce yok sayması.

## Görev 1: JDBC özel güven deposu

**Files:** model/TlsProfile.java, model/ConnectionProfile.java, cli/OperatorConfigLoader.java, oracle/OracleTlsContext.java, oracle/OracleConnector.java. Testler cli/OperatorConfigTest.java ve oracle/OracleTlsConnectionTest.java içinde olur.

**Interfaces:** TlsProfile(Path trustStore, String trustStoreType, String passwordRef). ConnectionProfile yedinci tls parametresini ve eski altı parametreli kurucuyu sağlar. OracleTlsContext.create(TlsProfile, CredentialProvider) bağlantıya özel SSLContext verir. JKS ve PKCS12 kabul edilir. Anahtar girdisi veya boş güven deposu reddedilir. Dosya en fazla 16 MiB, girdi sayısı en fazla 256 olur.

- [x] Eski kodda özel TLS JSON'u kabul testinin başarısızlığını gözle. Alan eksikliği, yanlış tür, ham parola alanı ve TCP ile kullanımın reddini sınayan testleri ekle.
- [x] İsteğe bağlı TLS modelini ve kapalı JSON çözümlemesini uygula. Göreli güven dosyası yolu operatör ayar dosyasına göre çözülür.
- [x] JDK ile gerçek yerel TLS kontrolü ekle. Özel CA doğru olduğunda TLS el sıkışması geçmeli, yanlış CA veya parola reddedilmelidir. Kontrol sunucusu Oracle protokolü uygulamadığından veritabanı bağlantısı başarısı beklenmez.
- [x] Bağlantıya özel SSLContext ve OracleDataSource yolunu uygula. Sır dizilerini ve sınırlı dosya tamponunu finally içinde temizle. Mevcut TCP şifreleme yolunu koru.
- [x] Kaynak ve hedef güveninin bağımsızlığını ve genel JVM güven ayarının değişmediğini doğrula. Özel TLS ayarlı native apply seçimini workspace, istemci başlatma ve ID tahsisi öncesinde reddet. Native kanalın doğrudan kullanımında da aynı engeli uygula.
- [x] Birim, ilgili gerçek Oracle bağlantı ve native regresyon kapılarını çalıştır. Şema, örnek ve güvenli operatör yönergesini güncelle. Son kabulden önce değişikliği bağımsız incelemeye dahil et.

## Bu alt bileşenden sonraki açık TLS işleri

Bu belge JDBC özel güven deposu alt bileşenini uygular. Native wallet uygulaması [ayrı planda](2026-11-16-native-tcps-trust.md) geliştirilmiştir. Hedefli iki gerçek istemci kontrolü geçti. Geniş regresyon ve yeni artifact kapıları o planda açık kalır.

- [x] SQL*Plus ve SQLcl için doğrulanmış wallet yolu ve sunucu kimliği sözleşmesini hazırla. Parolayı JVM başlangıç seçeneklerine aktarma. Destek sınırını operatöre açık göster.
- [x] Native ayarın gerçek istemciye doğru aktarılmasını test et. Eksik veya desteklenmeyen kombinasyonda ID ayırmadan dur.
- [ ] DBA uç noktası geldiğinde geçerli güven, yanlış güven ve yanlış sunucu kimliği ile gerçek Oracle TCPS kabulünü çalıştır. Gereken istemci kimlik doğrulama türü DBA hazırlığıyla belirlenir. Karşılıklı TLS test edilmeden desteklenmiş sayılmaz.

Bu alt bileşen, native wallet ve ilk plandaki diğer açık kapılar tamamlanmadan madde 12 tamamlandı denmez. Son commit ve push Türkçe ASCII mesajla yapılır. Ara test başarıları sürüm adayı oluşturmaz.
