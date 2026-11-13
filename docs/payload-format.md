# Tipli veri ve maskeleme

Author: Mehmet KARACAN
Date: 2026-11-14

Oracle Data Transfer seçimini aynı SCN üzerinden tekrar okuyarak sürümlü NDJSON kayıtlarına ve LOB akışlarına çevirir. Bu belge veri kodlama katmanını açıklar. Şifreli paket, hedef çakışma raporu ve yükleme motoru ayrı geliştirme maddeleridir.

## Kayıt sözleşmesi

Her UTF-8 NDJSON satırında `formatVersion`, `id` ve `values` alanları vardır. Sürüm 1'dir. Kimlik kaynak veritabanı, tablo ve sıralı tipli anahtardan oluşur. `values` içindeki anahtar kolonları kimlikle aynı olmalıdır. Bilinmeyen veya yinelenen JSON alanları, bozuk UTF-8, yarım satır, hatalı tipler ve bilinmeyen sürüm reddedilir. Satır sonu LF baytı zorunludur. Metindeki satır sonları JSON içinde kaçışlıdır.

Her kolon değeri `type`, `value`, `zoneId` ve `lob` alanlarını taşır. NULL için hem `value` hem `lob` null olur. Skaler değerler JSON sayısı yerine tipli metinle saklanır. Hata mesajları payload içeriğini göstermez.

| Tip | Gösterim ve kontrol |
| --- | --- |
| NUMBER | Ondalık metin. Oracle'ın 20 taban yüz basamağı sınırı uygulanır. Hedef precision ve scale için sessiz yuvarlama yapılmaz |
| VARCHAR2, NVARCHAR2 | Unicode metin. Oracle boş metni NULL kabul eder. Hedef karakter kümesi, bayt ve karakter sınırları kontrol edilir |
| CHAR, NCHAR | Kaynaktan okunan boşluk dolgusu korunur. Maske sabiti kaynak kolonun byte veya karakter birimiyle doldurulur |
| DATE | Saat dilimsiz ISO tarih ve saat. Kesirli saniye kabul edilmez |
| TIMESTAMP | Saat dilimsiz ISO tarih ve saat. Nanosaniye hassasiyeti korunur, dar hedef hassasiyeti reddedilir |
| TIMESTAMP_WITH_TIME_ZONE | ISO offset değeri ve varsa Oracle bölge adı. DST çakışmasında özgün offset korunur. Java ve Oracle bölge kuralları uyuşmazsa işlem durur |
| RAW | Büyük harfli hex metni. Hedef bayt sınırı kontrol edilir |
| BLOB | İkili LOB akışı ve referansı |
| CLOB, NCLOB | Katı UTF-8 LOB akışı ve referansı |

NCHAR ve NVARCHAR2 için supplementary Unicode karakterleri iki uzunluk birimi sayılır. Oracle UTF8 karakter kümesinde de surrogate birimleri dikkate alınır. VARCHAR2 ve CHAR byte kontrolü, JDBC sürücüsünün gerçek Oracle karakter kümesi dönüştürücüsünü kullanır. Temsil edilemeyen metin replacement karakteriyle sessizce değiştirilmez.

Bağlantısız `decode` tip, precision ve temel uzunluk kontrollerini yapar. Bağlantılı `decode` metin karakter kümesi kontrolünü de yapar. `BindValue.bind` kullanılacak bağlantıyı ayrıca kontrol eder. Karakter kümesi bilgisi `NLS_DATABASE_PARAMETERS` üzerinden salt okunur alınır. Henüz toplu metadata önbelleği yoktur. Büyük hacim performans kabulü son teslim maddesinde yapılacaktır.

## LOB akışları

LOB referansı `id`, `byteLength`, `characterLength` ve `sha256` alanlarını içerir. BLOB için characterLength -1'dir. Metin LOB uzunluğu UTF-16 birimleriyle sayılır, byteLength UTF-8 akışına aittir. Boş LOB sıfır baytlı referans taşır ve NULL'dan ayrılır.

`LobSink` içeriği akışla alır. `finish` yalnız akış kapandıktan sonra çağrılır. Başarısız yazımda sink kısmi içeriği iptal etmelidir. Ürün kodlayıcısı plaintext geçici dosya oluşturmaz. Testlerdeki küçük bellek deposu ürün depolama çözümü değildir.

Geri açma, uzunluk ve SHA-256 kontrolünden sonra aynı JDBC bağlantısında geçici LOB üretir. CLOB ve NCLOB locator içeriği tekrar UTF-8 olarak okunup karşılaştırılır. Böylece sürücü veya karakter kümesi dönüşümündeki kayıp bind öncesinde reddedilir. `BindValue` SQL yürütülene kadar açık tutulmalı, ardından kapatılmalıdır. Hata sırasında geçici locator serbest bırakılır. Gerçek ID RETURNING ile birlikte LOB kullanımı ID eşleme maddesinde ayrıca doğrulanacaktır.

## Maskeleme ve limitler

`masked: true` alanı `maskValue` yoksa NULL üretir. NOT NULL kolon için aynı tipte dolu bir sabit gerekir. Maskeleme kaynak değer kodlanmadan önce uygulanır. Maskelenmiş LOB içeriği LOB deposuna okunmaz. PK, unique, match ve izlenen ilişki kolonları maskelenemez. Şifreli paket ve sonraki önizleme aynı maskelenmiş payload'ı tüketmelidir. Hedef önizleme bu aşamada henüz uygulanmamıştır.

Toplam boyut NDJSON satırlarının LF dahil baytları ile LOB akışlarının baytlarını birlikte sayar. Varsayılan üst sınırlar 100.000 kayıt, 1 GiB toplam veri, 1 MiB NDJSON satırı ve 64 MiB LOB'dur. Daha düşük profil limitleri uygulanır. Parça başına 4 MiB sınırı şifreli paket katmanının sorumluluğudur.

Tüketici ancak bütün satırlar ve son kaynak metadata kontrolü başarılı olduğunda çıktıyı tamamlanmış sayabilir. Sonradan gelen hata daha önce yazılan kısmi çıktıyı da geçersiz kılar. Seçim nesnesi hata sonrası kullanılamaz.

## Doğrulama kapsamı

Gerçek Oracle testleri 40 anlamlı basamaklı NUMBER, Unicode, CHAR dolgusu, DATE, TIMESTAMP(9), DST'nin iki offset'i, RAW ve NULL/boş/dolu BLOB, CLOB, NCLOB geri yazımını kapsar. Aynı uzunlukta değiştirilmiş LOB, kesik içerik, yanlış karakter sayısı, hatalı UTF-8 ve kaynak metadata değişikliği reddedilir. Kayıplı CLOB yazımı gerçek geçici locator'ın JDBC yazıcısına hata enjekte edilerek sınanır. Ayrı bir ASCII Oracle ortamı kullanılmamıştır.

64 MiB sınırı sabit bellekli üretilmiş akışla sınanır. Bu test 64 MiB verinin gerçek Oracle'a yazıldığı veya ürünün 100.000 kayıt performans kabulünü geçtiği anlamına gelmez.

Oracle kaynakları: [NUMBER ve veri tipleri](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/Data-Types.html), [Unicode uzunluk kuralları](https://docs.oracle.com/en/database/oracle/oracle-database/19/nlspg/supporting-multilingual-databases-with-unicode.html) ve [Oracle karakter dönüşümü](https://docs.oracle.com/en/database/oracle/oracle-database/26/jajdb/oracle/sql/CHAR.html).
