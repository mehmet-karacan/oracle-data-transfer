# Oracle Data Transfer hacim kabulü

Author: Mehmet KARACAN
Date: 2026-11-14

Bu rehber gerçek Oracle kayıtlarıyla hacim testlerini çalıştırmayı ve ölçüm sınırlarını açıklar. Bir testin depoda bulunması geçtiği anlamına gelmez. Güncel sonuçlar [uyumluluk belgesi](compatibility.md) ve [ilerleme kaydı](../implementation-progress.md) üzerinden izlenir.

## Koşum

Yerel test bağlantısı `.local/credentials.env` içinde hazırlanmış olmalıdır. Testler yalnız kendilerinin oluşturduğu rastgele `ODT_TEST_` nesnelerine yazar. Bu hesap fixture oluşturmak için DDL kullanır. Ürün aktarım akışında DDL gerekmediği kabulü ayrı düşük yetkili hesapla yapılır.

```powershell
./mvnw.cmd -B -Pvolume-it verify
```

Tek bir senaryo için:

```powershell
./mvnw.cmd -B -Pvolume-it '-Dtest=MainTest' '-Dit.test=VolumeLobOperatorIT' verify
./mvnw.cmd -B -Pvolume-it '-Dtest=MainTest' '-Dit.test=VolumeRowsOperatorIT' verify
./mvnw.cmd -B -Pvolume-it '-Dtest=MainTest' '-Dit.test=VolumeLobIsolationIT' verify
./mvnw.cmd -B -Pvolume-it '-Dtest=MainTest' '-Dit.test=VolumeScalarIsolationIT' verify
```

`volume-it` ayrı bir test JVM'i kullanır. `-Xms64m -Xmx512m` ayarı ve tek fork ile çalışır. Test kendi maksimum heap değerini ayrıca denetler. `oracle-it`, `oracle-smoke`, `sqlclient-it` ve `portable-it` bu hacim testlerinin yerine geçmez. Son kabul koşumuna hacim profili ayrıca eklenmelidir.

Bu senaryolar komut yönlendirmesini aynı test JVM'inde çağırır. Ayrı taşınabilir süreç kabulü değildir. `odt.test.launcher` verilmez. Operatör test yardımcısının ayrı süreç için kullandığı süre ve çıktı sınırları bu hacme göre ölçülmemiştir.

## Senaryolar

`VolumeLobOperatorIT` kaynakta ve hedefte farklı içerik taşıyan gerçek 64 MiB BLOB oluşturur. Dışa aktarma, paket doğrulama, önizleme, açık UPDATE kararı, uygulama ve uzlaştırmayı çalıştırır. Kaynak ve hedef içerikleri JDBC akışından tekrar okunur. Boyut ve SHA-256 değerleri önceden ayrı .NET hesabıyla üretilmiş sabitlerle karşılaştırılır. Daha sonra kaynağa bir bayt eklenir. Sınırı aşan dışa aktarımın başarılı paket yayımlamadığı ve hedefin değişmediği doğrulanır.

LOB deseni tekrar eden 64 KiB bloklardan oluşur ve sıkıştırılabilir. Şifreli dosyanın 64 MiB'den küçük olması beklenebilir. Açılmış içerik boyutu ile dosya boyutu ayrı kaydedilir. Bu koşum rastgele veya sıkıştırılamayan verinin ağ ve disk maliyetini ölçmez. 64 MiB CLOB veya NCLOB kapasitesi olarak da sunulmaz.

`VolumeRowsOperatorIT` 100.000 sayısal anahtarlı kayıt oluşturur. Her kaydın ikinci kolonunu anahtardan bağımsız beklenen formülle doğrular. Paket içindeki anahtarları tekilleştirerek bütün kapsamı kontrol eder. Kaynağa 100.001'inci kayıt eklendiğinde yeni dışa aktarım reddedilmelidir. Önceden doğrulanmış 100.000 kayıtlık paket, açık INSERT_PRESERVE kararlarıyla hedefe uygulanır. Hedefte önceden bulunan ayrı kayıt korunur. Sonuç bağımsız sıralı JDBC sorgusuyla her kayıt için kontrol edilir ve journal üzerinden uzlaştırılır.

Bu sınıfta dışa aktarma, önizleme ile karar planı ve tam aktarım ayrı testlerdir. `rows-100k-export` yalnız dışa aktarmayı, `rows-100k-plan` hedefe yazmadan karar planına kadar olan aşamaları ölçer. Önizleme belgesi bağımsız açılarak bütün kaynak anahtarlarının bulunduğu ve ilgisiz hedef kaydının aday gösterilmediği doğrulanır. Bu iki rapor hedefe aktarım veya uzlaştırma kabulü değildir. Tam senaryonun rapor adı `rows-100k-transfer` olur. Önceki `rows-100k-full` raporları tarihsel kayıttır.

```powershell
./mvnw.cmd -B -Pvolume-it '-Dtest=MainTest' '-Dit.test=VolumeRowsOperatorIT#exportsAndVerifies100000RowsAndRejectsOneExtraSourceRow' verify
./mvnw.cmd -B -Pvolume-it '-Dtest=MainTest' '-Dit.test=VolumeRowsOperatorIT#previewsAndPlans100000RowsWithoutChangingTheTarget' verify
```

`VolumeLobIsolationIT`, 1 MiB BLOB ile saklama türü ve transaction izolasyonu karşılaştırması yapar. SecureFile ve BasicFile için SERIALIZABLE, ayrı kontrol için SecureFile ile READ COMMITTED kullanır. Güncellenen bütün baytları commit öncesinde kontrol eder. Sonrasında rollback yapıp eski içeriğin korunduğunu doğrular. Kontrol deneyinin izolasyonu ürünün izolasyonunu değiştirmez. Mevcut ortamda SecureFile ile SERIALIZABLE yeniden okuması başarısız olduğu için bu kabul açık kalır.

`VolumeScalarIsolationIT` ürün ve journal olmadan 1000 sayısal INSERT çalıştırır. Yeni fixture ile önceden kullanılmış blokları ve ayrı READ COMMITTED kontrolünü karşılaştırır. Her değer işlem içinde okunur. Rollback sonrasında ikinci bağlantı eski kontrol kaydını doğrular. Bu deney büyük ürün kabulünün yerine geçmez. Koşum ve sonuç [sayısal yazım incelemesindedir](scalar-isolation.md).

## Ölçüm ve yorum

Ölçümler `target/volume-reports` altına benzersiz JSON dosyaları olarak yazılır. Aşama süreleri milisaniyedir. `sampledPeakHeapBytes` test JVM'inin 25 ms aralıklarla örneklenen heap kullanımının en büyük değeridir. İşletim sistemi RSS değeri, Maven sürecinin belleği, Oracle sunucu belleği veya anahtar üreten ayrı JVM'in belleği değildir.

`passed` alanı test gövdesindeki doğrulamalar tamamlandığında işaretlenir. Fixture temizliği ve JUnit sonucu ayrıca başarılı olmalıdır. Esas kabul kanıtı Maven çıkış durumu ile ilgili Failsafe test raporudur. Başarısız ölçümler silinmez veya başarılı sonuç gibi gösterilmez.

Toplam bir GiB, satır başına bir MiB, kayıt sayısı, LOB ve girdi çerçevesi sınırları bir kapasite veya süre garantisi oluşturmaz. Bu iki senaryo bütün limitlerin aynı anda doldurulduğu bir yük testi değildir. Daha geniş profil veya farklı donanım için yeniden ölçüm gerekir.
