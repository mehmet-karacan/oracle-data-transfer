# Oracle Data Transfer bağımsız kaynak incelemesi

Author: Mehmet KARACAN
Date: 2026-11-16

Bu kayıt ayrı bağlamlarda yapılan salt okunur kod incelemelerini ve o anda doğrulanmış kapsamı saklar. Çalışan ürünün bütün kabul koşullarının geçtiğini bildirmez. İncelemeciler test, Oracle, native istemci veya dosya değişikliği çalıştırmadı.

## Kaynak kimliği

Dal codex/profile-foundation, başlangıç HEAD değeri 43bb8cf4cf58507784c4c978140d872a5ec19409 oldu. İncelemeler ilgili commit edilmemiş ve izlenmeyen kaynakları da kapsadı. İnceleme bitişindeki 192 üretim Java dosyası için yol ve SHA-256 satırlarının sıralı UTF-8 birleşim özeti aşağıdadır. Bu kimlik bütün dosyaların tek tek incelendiği iddiası değildir. İncelenen kapsam aşağıda ayrıdır.

Kaynak kümesi SHA-256: d7e15305378a01c0a4fa397c919a9e19f8c77c86641547e2aa9749e2d6a3f78a

Satırlar göreli dosya yolu, tek boşluk, küçük harfli SHA-256 ve LF biçimindedir. Birleşim son LF içerir. Bu inceleme imzalı sürüm onayı değildir. Son kaynak veya artifact değişirse gerekli inceleme ve test kapsamı yeniden değerlendirilir.

## Bağımsız SQL incelemesi

standalone_sql_review bağlamı SQL şema, envanter, nesne, sequence, ön görüntü ve son görüntü kontrollerini okudu. Main ve TransferCommands render-sql yolu, ScriptArtifact, SqlOutputFile, ilgili testler ve işletim belgeleri de kapsamdaydı. İstek requesting-code-review skill'indeki ayrı bağlam kuralıyla verildi. Tam konuşma geçmişi aktarılmadı.

İlk geçişte önemli bir bulgu doğrulandı. Onaylı metadata yalnız P, U ve R constraint türlerini içeriyordu. CHECK koşulu plan onayından sonra ve SQL kontrolü yakalanmadan önce değiştirildiğinde yeni başlangıç olarak kabul edilebiliyordu. Yakalama sonrası nesne kontrolleri bu onay boşluğunu kapatmıyordu.

Bulgu gerçek Oracle testinde dört değişim türüyle tekrarlandı. Uzun koşulun 4.000 karakter sonrasındaki değişikliği de eski metadata özetine yansımadı. TableMetadata.checkConstraintsHash ve tam LONG koşul okumasıyla düzeltildi. Durum alanları, NULL ve uzunluk sınırları, tablo kimliği, sürüm ve kayıt sayısı özete bağlandı. Hedefli koşumda on codec birim ve beş Oracle testi geçti. İncelemeci düzeltmeyi ve mevcut koşum kaydını tekrar okuyarak bulgunun kapandığını bildirdi. Ayrıntı [ilerleme kaydındadır](../implementation-progress.md).

İnceleme kalıcı ID eşlemelerinin dosyadan önce günlüğe yazılmasını, özel erişimli ve üzerine yazmayan dosya yayınını, eski kayıt kilitlerini ve audit dahil son görüntü kontrolünü uygun buldu. Elle yürütmenin MANUAL_PENDING olarak kalması ve commit olaylarının uydurulmaması korundu. Fiziksel dosya ve kaynak kökeni kontrolleri son dağıtım kabulünün yerine sayılmadı.

## Şifreleme ve karar motoru incelemesi

crypto_decision_review bağlamı archive, codec, decision ve ilgili conflict kodunu okudu. Metadata ve profil modelleri, FK dönüşümü, yürütme ve günlük sınırları, operatör belgeleri ve ilgili test kaynakları gerektiği ölçüde incelendi. Başka alt incelemeci kullanılmadı.

Kapalı JOSE header ve algoritma listeleri, RSA anahtar boyutu ve rolleri, güvenilir imzalayıcı, manifest imzası, parça kimliği ve sırası, GCM doğrulaması ve sınırlı açma denetlendi. VerifiedPackage üretilmeden önce tüm kayıt ve başvurulan LOB parçalarının doğrulanması, yetim LOB reddi ve sonraki okuma doğrulamaları incelendi.

Karar motorunda tam kayıt kararları, paket, profil, hedef ve özgün önizleme bağları, doğrulanmış iş eşleşmesi, SKIP ayrımı, NULL üzerine yazma, parent grafiği, birleşik FK sırası, unique parent referansları ve gerçek eşlemeler değerlendirildi. Planın tekrar yüklenirken yeniden DecisionPlanner doğrulamasına girmesi ve belirsiz commit sonrasında otomatik tekrar olmaması incelendi.

Bu kapsamda doğrulanmış Critical, Important veya Minor kaynak bulgusu bildirilmedi. Normal CLI raporlarına açık iş verisi, parola veya özel anahtar taşındığı görülmedi. Açık kolon ve trigger ayrıntısı ayrı operatör işlemi olarak değerlendirildi. Yeni CHECK hash alanının metadata üzerinden önizleme bağına girdiği ve eksik eski alanların strict codec tarafından reddedildiği kontrol edildi.

## Bu incelemenin kapatmadığı koşullar

CREATE yetkisiz gerçek hesap, gerçek TCPS, 100.000 kayıt ve 64 MiB LOB uygulama kapasitesi ortam ve koşum kanıtı gerektirir. Bilinen başarısız hacim sonuçları açık tutuldu. Test kaynaklarının okunması veya tanımlı ürün limitleri başarılı kapasite sonucu sayılmadı.

Son Maven, Oracle ve native koşumlar, gerçek istemci dosya komutu ve son taşınabilir dağıtım ayrıca doğrulanmalıdır. Yerel journal'ın dış sabitleme olmadan eski geçerli sona döndürülmesini mutlak saptama, başka bilgisayarda mutlak tek uygulama, bellek ve disk fiziksel silme veya operatör onaylı trigger'ın bütün dış etkileri tasarım güvencesi sayılmadı. Bu sınırların gerekçesi mevcut tasarım ve işletim belgeleridir.

Sonuç yalnız belirtilen kaynak kapsamı için inceleme kaydıdır. Son sürüm kabulü [kabul izleme tablosundaki](../operations/acceptance-status.md) bütün açık koşulların güncel kanıtına bağlıdır.
