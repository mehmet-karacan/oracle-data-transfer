# Oracle Data Transfer transaction uygulaması

Author: Mehmet KARACAN
Date: 2026-11-14

## Güncel kapsam

ApplyEngine doğrulanmış paket ve karar planını mevcut Oracle tablolarına tek SERIALIZABLE transaction içinde uygular. INSERT, seçili kolon UPDATE, mevcut kaydı kullanma, kaynak anahtarı koruma ve yeni anahtar üretimi aynı akışta birleşir. İşlem günlüğü ve yerel çalışma kaydı operatör bilgisayarındadır.

Motor, açık UPDATE trigger üretim politikası ve tam Oracle regresyonu tamamlanmıştır. Bu maddenin temiz koşumunda 166 birim ve 167 canlı Oracle testi geçti. Sonraki maddede tamamlanan günlük yükleme ve uzlaştırma [kurtarma rehberindedir](operations/recovery.md). Bu belge bütün ürünün sürüm kabulü değildir.

## Oturum sahipliği ve çalışma sırası

Çağıran yalnız bu aktarım için yeni, autocommit kapalı OracleSession açar. LocalRunGuard ve EncryptedRunJournal aynı RunBinding ile oluşturulur. ApplyEngine.apply bu kaynakları kullanır fakat kapatmaz. Kaynakların kapatılması çağırana aittir.

1. Paket, profil, karar, hedef ve günlük bağları kontrol edilir. Yerel çalışma hakkı doğrulanır.
2. Kararlar şifreli günlüğe byte ve kayıt sınırına uygun gruplar halinde yazılır. Tam karar özeti doğrulanınca DECIDED kaydedilir.
3. Hedef oturumuna gönderilen ilk SQL `SET TRANSACTION ISOLATION LEVEL SERIALIZABLE` olur. Başarısız başlangıçta çağıranın önceden açık işi rollback edilmez. Başlangıç başarılıysa bundan sonraki hata motorun kendi transaction kapsamındadır.
4. Canlı hedef kimliği, metadata ve profil dışından gelen FK kataloğu yeniden karşılaştırılır. INSERT yapılacak heap tabloların ertelenmiş segment engeli kontrol edilir.
5. UPDATE ve SKIP_REUSE hedefleri tablo ve tipli anahtar sırasıyla kilitlenir. Önizleme değerleri ve LOB özetleri yeniden kontrol edilip ön görüntüler günlüğe yazılır.
6. Etkin kayıtların bağımsız anahtar tahsisleri DML öncesinde kalıcı yazılır. Identity ve trigger sonucu beklenen kolonlar bekleyen olarak saklanır. Sequence tüketimi rollback ile geri dönmez.
7. Mevcut hedefi kullanan eşlemeler kaydedilir. Desteklenen döngülerin yalnız gereken mevcut FK'ları ertelenir. Parent önce olacak şekilde INSERT ve UPDATE uygulanır. Gerçek RETURNING değerleri gelen referanslara yansıtılır.
8. Her yazımın gerçek hedef değerleri kontrol edilir ve son görüntüsü şifreli günlüğe yazılır. Tam payload ikinci kez bellekte biriktirilmez. Son kontrol için gerçek hedef anahtarı, seçilmiş kolon kümesi ve tipli görüntü özeti tutulur.
9. Bütün etkin kayıtlar yeniden okunur. Daha sonraki yazımın önceki kaydı değiştirmesi de yakalanır. FK doğrulaması, metadata, gelen referanslar, paket ve yerel çalışma hakkı yeniden kontrol edilir.
10. READY_TO_COMMIT kalıcı yazılmadan commit gönderilmez. Çalışma kilidi son kez doğrulanır. Commit bir kez çağrılır. Bilinen sonuç terminal günlük olayına yazılmaya çalışılır.

Mevcut hedef çocukları kendiliğinden başka parent'a taşınmaz. Çocuk UPDATE kararında FK kolonu açıkça seçilmişse yalnız o kaydın bağlantısı dönüştürülür. Birleşik FK kolonları birlikte seçilmelidir. Aynı hedef tabloya yönelen farklı kaynak profillerinin son görüntüsü kendi kolon seçimiyle doğrulanır.

## UPDATE trigger üretimi

Kolon profilindeki isteğe bağlı `targetGeneratedOnUpdate` alanı varsayılan olarak false olur. INSERT için kullanılan `targetGenerated` alanından ayrıdır. Yalnız etkin UPDATE trigger tarafından üretildiği keşfedilen skaler audit kolonlarına izin verir. Trigger gövdesinin önizleme sırasında ayrıca onaylanması gerekir. Keşfedilen UPDATE yazım kolonlarından biri açık izne sahip değilse karar planı kurulmaz.

Stable key, eşleştirme, PK, unique constraint, unique indeks ve fiziksel ya da mantıksal ilişki kolonları bu izinle değiştirilemez. LOB, identity, virtual, maskelenmiş veya dışlanmış kolonlar da kabul edilmez. Operatör aynı audit kolonunu UPDATE kolon seçimine ekleyemez. Diğer kolonlarda NULL ile üzerine yazma ayrıca açık izin gerektirir.

İlk UPDATE sonrasında gerçek audit değeri okunur ve şifreli son görüntüye alınır. Sonraki kontroller bu gerçek değeri tam karşılaştırır. Audit izni sonraki değişiklikleri görmezden gelmez. İzin kümesi kaynak ve hedef tabloyla birlikte RunBinding içinde planın ayrılmaz parçasıdır.

## Sonuç sözleşmesi

| ApplyOutcome | Anlamı |
| --- | --- |
| NOT_STARTED | Motor kendi transaction başlangıcını tamamlamadı. Çağıranın önceden açık işi geri alınmadı |
| COMMITTED | Commit çağrısının başarılı yanıtı alındı |
| ROLLED_BACK | Commit öncesi hata sonrası rollback başarılı yanıt verdi |
| COMMIT_UNKNOWN | Commit çağrısı hata verdi. Hedef sonuç kesin değil |
| ROLLBACK_UNKNOWN | Commit öncesi hata oluştu fakat rollback yanıtı da doğrulanamadı |

`journalRecorded` yalnız terminal olayın kalıcı yazım sonucudur. Commit başarılı yanıt verdikten sonra COMMITTED olayı yazılamazsa sonuç yine COMMITTED olur ve `journalRecorded=false` döner. Böyle bir süreç çökmesinden sonra yerel dosyada yalnız READY_TO_COMMIT kalabilir. Sonraki kurtarma bu dosyayı belirsiz olarak değerlendirmelidir.

COMMIT_UNKNOWN durumunda motor tekrar commit, yeni ID üretimi veya rollback çağrısı yapmaz. Rollback yanıtı bilinmiyorsa ROLLED_BACK olayı yazılmaz. Hata kodları kayıt değerlerini veya sürücünün ham mesajını taşımaz. ORA-08177 ve ORA-00001 otomatik tekrar edilmez. Yeni deneme yeni önizleme ve karar gerektirir.

## Oracle segment sınırı

Oracle 19c, segmenti henüz oluşturulmamış boş tabloya SERIALIZABLE transaction içinde ilk INSERT işlemini desteklemez. Bu durum gerçek testte ORA-08177 üretti. [Oracle 19c CREATE TABLE belgesi](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/CREATE-TABLE.html)

OracleSegmentReadiness bu heap tablo durumunu SELECT ile bulur ve TARGET_SEGMENT_NOT_READY engeli verir. Motor tablo veya segment oluşturmaz, izolasyonu düşürmez ve hatayı otomatik tekrar etmez. Ortam sahibi fiziksel hazırlığı değerlendirmelidir. Bu kontrol bölüm yönlendirmesi, henüz oluşmamış interval partition veya bütün depolama koşulları için kabul kanıtı değildir.

Boş hedefle başarılı aktarım testlerinin fixture tabloları SEGMENT CREATION IMMEDIATE ile oluşturulur. Ayrı olumsuz fixture SEGMENT CREATION DEFERRED kullanır. Bu DDL yalnız izinli ODT_TEST_ test nesnelerine aittir. Ürün yükleme akışına DDL eklenmez.

## Doğrulama kapsamı

ApplyEngineIT iki oturumlu gerçek unique yarışını ve transaction başladıktan sonra değişen ön görüntüyü sınar. Gerçek commit sonrasında JDBC yanıt hatası enjekte edilir. Bu test ağ katmanında fiziksel bağlantı kesme kabulü değildir. Kaybolan rollback yanıtı da kesin geri alma olarak sunulmaz.

Hedefli testler gerçek UPDATE ve LOB yazımı, yanlış etkilenen satır sayısı, günlüğün commit öncesi başarısızlığı, terminal günlük hatası, daha sonraki hedef değişimi ve çağıranın açık işinin korunmasını kapsar. DependencyOrderIT ile GeneratedKeyIT motor üzerinden gerçek döngü, identity, trigger ve LOB sonuçlarını da doğrular. Ayrı bileşen testleri kalıcı yazım ve günlük bozulma sınırlarını kontrol eder.

Bu testler 100.000 kayıt hacmi, gerçek düşük yetkili hesap, canlı TCPS ve bağımsız kabul incelemesinin yerine geçmez. Güncel koşum kanıtları [ilerleme kaydındadır](implementation-progress.md). Günlük sınırları [işlem günlüğü sözleşmesinde](journal-format.md) açıklanır.
