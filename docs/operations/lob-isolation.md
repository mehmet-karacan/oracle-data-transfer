# Oracle Data Transfer LOB kabul bulgusu

Author: Mehmet KARACAN
Date: 2026-11-14

Gerçek kapasite kabulünde SecureFile BLOB güncellemesi sonrası aynı SERIALIZABLE transaction içinde yeniden okuma başarısız oldu. Aktarım motoru COMMIT göndermek yerine ROLLED_BACK sonucu verdi. Bu belge çözüm veya genel Oracle hatası ilanı değildir. Gözlenen davranışı ve DBA incelemesi için gerekli kanıtı toplar.

## Gözlenen ortam

- V$VERSION BANNER_FULL sonucu Oracle Database 19c Enterprise Edition Release 19.0.0.0.0, Version 19.3.0.0.0 oldu.
- DBA_REGISTRY_SQLPATCH sorgusu sıfır kayıt döndürdü. Bu sonuç Oracle Home ikili patch envanterinin yerine geçmez.
- JDBC sürücüsü ojdbc17 23.26.4.0.0, Java Eclipse Temurin 21.0.13+9-LTS oldu.
- Bütün deneyler yalnız bu çalışma tarafından oluşturulmuş rastgele ODT_TEST_ tablolarında yapıldı. İş tabloları, sunucu ayarları, hesap veya rol yetkileri değiştirilmedi.

## Tekrar üretim

1. ID NUMBER ve B BLOB kolonları olan izole tablo oluşturuldu.
2. 1 MiB içerik yazıldı ve fixture hazırlığı commit edildi.
3. Ayrı bağlantıda SET TRANSACTION ISOLATION LEVEL SERIALIZABLE çalıştırıldı.
4. Mevcut BLOB içeriğinin tamamı başarıyla okundu.
5. Aynı transaction içinde farklı içerik taşıyan BLOB ile UPDATE yapıldı.
6. Yeni SELECT üzerinden alınan BLOB içeriği okunurken ORA-01555 oluştu. JDBC bunu IOException içine sarılmış SQLException olarak iletti.
7. Transaction rollback edildi ve fixture temizlendi.

Geçici JDBC BLOB kullanmadan, önceden commit edilmiş ikinci kayıttan SQL alt sorgusuyla BLOB kopyalanınca da aynı hata oluştu. Sunucu tarafında DBMS_LOB.SUBSTR çağrısı da ORA-01555 verdi. Bu gözlemler hatayı paket şifrelemesinden ve yalnız JDBC locator okumasından ayırır.

| Kontrol | Gözlenen sonuç |
| --- | --- |
| SecureFile NOCACHE, SERIALIZABLE, JDBC geçici BLOB | Güncelleme sonrası okuma başarısız |
| SecureFile NOCACHE, SERIALIZABLE, mevcut kalıcı BLOB kopyası | Güncelleme sonrası okuma başarısız |
| SecureFile CACHE, SERIALIZABLE, mevcut kalıcı BLOB kopyası | Güncelleme sonrası okuma başarısız |
| BasicFile PCTVERSION 10, SERIALIZABLE, geçici BLOB | Güncellenen bütün baytlar doğru okundu |
| BasicFile PCTVERSION 10, SERIALIZABLE, kalıcı BLOB kopyası | Güncellenen bütün baytlar doğru okundu |
| SecureFile NOCACHE, READ COMMITTED, geçici BLOB | Güncellenen bütün baytlar doğru okundu |

READ COMMITTED yalnız ayrı kontrol deneyinde kullanıldı. Ürünün SERIALIZABLE sözleşmesi değiştirilmedi. BasicFile dönüşümü de yalnız testin kendi tablosunda yapıldı. Mevcut hedef tabloları dönüştürme önerisi veya yetkisi değildir.

İlk READ COMMITTED kontrolü fixture oluşturma aşamasındaki bağlantı okuma zaman aşımı nedeniyle tamamlanamadı. Yeni ve ayrı fixture ile tekrar koşumunda yukarıdaki başarılı sonuç alındı. Bu tekrar ürün aktarımının otomatik yeniden denenmesi değildir.

## 64 MiB kabulündeki etkisi

Dışa aktarma, şifreli paket doğrulama, hedef önizleme ve karar oluşturma geçti. UPDATE sonrasında commit öncesi hedef BLOB doğrulamasında IO_FAILED döndü. Motor sonucu ROLLED_BACK ve journalRecorded true oldu. Bu koşum 64 MiB uçtan uca başarı kanıtı olarak kabul edilmedi.

2026-11-14 13:25 tarihinde ayrıca 64 MiB BasicFile uçtan uca kontrolü yapıldı. Bu koşumda apply ORACLE_8177 ve ROLLED_BACK sonucu verdi. Günlük kaydı başarılıydı. Ayrı JDBC okuması hedefteki eski 64 MiB içeriğin SHA-256 değerini doğruladı. Dolayısıyla küçük BasicFile kontrolünün geçmesi 64 MiB kapasite başarısı olarak yorumlanamaz. ORA-08177 nedeninin ayrıca araştırılması gerekir. Ürün otomatik tekrar veya kısmi commit yapmadı.

## DBA incelemesi için

Gerçek Oracle Home RU ve tekil patch envanteri doğrulanmalıdır. Yukarıdaki küçük senaryo aynı ortamda ve kurumun onaylı güncel 19c RU ortamında karşılaştırılabilir. Oracle desteğinde bu SecureFile ve SERIALIZABLE davranışının bilinen bir sorun olup olmadığı araştırılmalıdır. Uygulama tarafında doğrulama atlanarak, işlem ortasında commit edilerek veya sessizce izolasyon düşürülerek başarı üretilmemelidir.

Oracle, [BasicFiles ve SecureFiles saklama türlerini](https://docs.oracle.com/en/database/oracle/oracle-database/19/adlob/using-oracle-LOBs-storage.html) ayrı tanımlar. [LOB locator ve transaction sınırları](https://docs.oracle.com/en/database/oracle/oracle-database/19/adlob/advanced-design-considerations.html) yeniden okuma davranışının değerlendirilmesi için ilgili resmi kaynaktır. Bu kaynaklar yukarıdaki ortam için belirli bir hata numarası veya patch çözümünü tek başına doğrulamaz.

CREATE yetkisi olmayan hesap ve gerçek TCPS kabulü için hazırlık gereksinimleri ayrı DBA hazırlık notunda açık kalır.
