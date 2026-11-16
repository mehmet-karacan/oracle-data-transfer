# Oracle Data Transfer commit yanıtı ağ kesintisi kabulü

Author: Mehmet KARACAN
Date: 2026-11-16

Bu belge gerçek TCP bağlantısında commit yanıtı kaybolduğunda gözlenen ürün davranışını kaydeder. Süreç sonlandırma ve JDBC exception enjeksiyonundan ayrı bir kabul testidir. Test yalnız operatör bilgisayarındaki geçici bağlantıyı ve kendi Oracle fixture nesnelerini kullanır.

## Yöntem

PortableCommitResponseIT iki ayrı senaryo çalıştırır. İlkinde yerel aracı hiçbir yanıtı engellemez. İkincisinde gerçek JDBC commit girişinde sunucudan istemciye gelecek yanıtın iletilmesi durdurulur. İstemciden sunucuya trafik açık kalır. Aracı içeriği çözmez, yorumlamaz veya loglamaz. OracleConnector içindeki zorunlu native şifreleme ve bütünlük ayarları değiştirilmez.

Aracı yalnız 127.0.0.1 üzerinde geçici port açar ve tek bağlantı kabul eder. Sunucu listener, kullanıcı, rol, güvenlik duvarı veya ağ ayarı değiştirilmez. Java aktarım tamponu yön başına 8 KiB olur. Test sonunda yalnız aracının kendi soketleri ve thread'leri kapatılır.

JDI bağlantısı Windows paylaşımlı bellek üzerinden kurulur. TCP debug portu açılmaz. Sürücünün PhysicalConnection.commit() girişine yalnız ApplyEngine.apply çağrı yığınında durulur. Bütün ürün thread'leri askıdayken yanıt bekletme kapısı kurulur. Ardından debugger ayrılır ve ürün devam eder. Süreç öldürülmez, yerel değişken okunmaz ve ürün kaynaklarına test kancası eklenmez.

Aracı gerçek sunucu baytlarını bekletirken bağımsız Oracle bağlantısı yeni hedef parent ve child kaydını okur. Ürün sürecinin hâlâ çalıştığı doğrulanır. Ancak bundan sonra aracının iki bağlantı ucu kapatılır. Böylece test ürünün gerçek commit yanıtını alamadığı durumu oluşturur. Java'nın [debugger ayırma davranışı](https://docs.oracle.com/en/java/javase/21/docs/api/jdk.jdi/com/sun/jdi/VirtualMachine.html#dispose()) ve [soket kapatma davranışı](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/Socket.html#close()) test yardımcılarının kullandığı resmi sözleşmelerdir.

## Gözlenen sonuç

2026-11-16 05:47 koşumunda iki Main birim ve iki gerçek ağ senaryosu geçti. Hata veya atlama yoktur. Süre 1 dakika 32 saniyedir. Kanıt .local/portable-wire-commit-response.log dosyasıdır.

Ardından 05:50 standart verify koşumu 238 birim testiyle geçti. Hata veya atlama yoktur. Kanıt .local/operator-wire-base-verification.log dosyasıdır. Üretim Java kaynakları bağımsız inceleme envanteriyle aynı kaldı.

Kesintisiz kontrolde ürün kod 0 ile COMMITTED verdi. Yanıt kaybında ürün normal hata işleme yolundan kod 4 ile çıktı. Günlüğün dosyada gerçekten bulunan son durumu COMMIT_UNKNOWN oldu. Bu sonuç yalnız READY_TO_COMMIT kaydının kurtarma sırasında belirsiz sayılması değildir.

Her iki senaryoda iki tahsis, iki gerçek eşleme ve iki son görüntü doğrulandı. Yeni parent ID 100, child birleşik anahtarı 100/1 oldu. Başlangıçtaki parent 0 ve child 0/77 korundu. Tablo sayıları ve JOIN sonucu bağımsız okundu. Aracı yalnız bir gerçek bağlantı geçirdi.

Yanıt kaybı sonrasında report kod 4 ve COMMIT_UNKNOWN verdi. Reconcile OBSERVED_AFTER gösterdi fakat commitProvenByObservation false kaldı. Gerçek veritabanı sırrıyla tekrar apply kod 3 ile engellendi. Belirsiz çalışmayı temizleme girişimi reddedildi. Günlük baytları değişmedi ve sonraki sequence değeri 101 oldu.

## Sınırlar ve tekrar koşum

Bu test paket 5'in gerçek Java runtime ve uygulama JAR'larını kullanır. Ağ yardımcıları yalnız test kaynaklarındadır. Paket 5 üretildikten sonra bu testler eklendiği için paket manifestinin kaynak ağacı özeti bu yeni test ve belgeyi içermez. Üretim Java kaynakları değişmedi. Önceki paket kabul raporu tarihsel kanıt olarak korunur.

```powershell
./mvnw.cmd -B -Pportable-it '-DforkCount=1' '-Dtest=MainTest' `
  '-Dit.test=PortableCommitResponseIT' `
  '-Dodt.portable.path=C:/innova/projeler/oracle-data-transfer/target/portable acceptance 5' `
  '-Dodt.test.launcher=C:/innova/projeler/oracle-data-transfer/target/portable acceptance 5/odt.cmd' verify
```

Kabul gerçek TCP test servisini ve Windows JDI desteğini gerektirir. Oracle bağlantısı aracıyı atlayıp başka bağlantıya yönelirse veya hedef commit bekletilen yanıt sırasında gözlenmezse test başarısız olur. Gözlenen güncel veri commit geçmişinin bağımsız kanıtı sayılmaz. Bu koşum TCPS, fiziksel güç kaybı, bütün workspace kaybı veya yüksek hacim kabulünün yerine geçmez.
