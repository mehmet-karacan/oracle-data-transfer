# Oracle Seçili Veri Aktarımı Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Bu belge yalnız geliştirme planıdır, uygulama başlatmaz.

**Goal:** Seçilen Oracle kayıtlarını ilişkileriyle şifreli taşımak, hedef çakışmalarını yönetmek ve yeni ID'leri gelen ilişkilere doğru yansıtmak.

**Architecture:** Operatör aracı kaynak ve hedefe ayrı zamanlarda bağlanabilir. Ön kontrol, şifreleme ve işlem günlüğü operatörde çalışır. Hedefe yalnız mevcut nesneler üzerinde SQL ve anonim PL/SQL gönderilir. Sınırlı SQL*Plus/SQLcl betik yolu aynı karar planını kullanır.

**Tech Stack:** Öneri Java 21, Maven Wrapper, Oracle JDBC Thin, Jackson streaming, Nimbus JOSE+JWT, picocli ve JUnit 5. Java runtime operatör dağıtımına dahil edilir. Kesin kütüphane sürümleri ilk görevde uyumluluk ve güvenlik kontrolüyle sabitlenir.

**Spec:** [Oracle Seçili Veri Aktarımı Tasarımı](../design/oracle-secili-veri-aktarimi-tasarim.md)

| Field | Value |
| --- | --- |
| Author | Mehmet KARACAN |
| Date | 2026-11-14 |
| Status | İncelemeye hazır geliştirme planı |
| Version | 0.1 |

## Global Constraints

- İlk sürüm Oracle kaynak ve Oracle hedef arasında çalışır.
- Hedefte zorunlu yardımcı tablo, sequence, saklı paket, Java bileşeni, database link veya scheduler işi de oluşturulmaz. Çalışma verileri operatörde tutulur.
- İlk dağıtım Windows x64 için taşınabilir uygulama klasörüdür. Java 21 çalışma ortamı pakete dahil edilir. Operatörde ayrıca Java kurulması gerekmez.
- Oracle 19c ilk doğrulama tabanıdır. Başka sürümlere test yapılmadan destek sözü verilmez.
- Seçilen aktarım tek hedef transaction içinde uygulanır. Parçalı commit ve CDC ilk sürüm dışındadır.
- Önerilen ilk profil limitleri toplam 100.000 kayıt, toplam 1 GiB açılmış veri, skaler satır başına 1 MiB ve LOB başına 64 MiB'dir. Veri parçaları en fazla 4 MiB açılmış içerik taşır.
- Şifreleme RSA-OAEP-256 ve A256GCM, manifest imzası PS256 kullanır. RSA anahtarı 3072 bittir. Algoritma izin listesi kapalıdır.
- CREATE, ALTER, DROP, TRUNCATE, GRANT ve DDL çağıran dinamik bloklar ürün yükleme akışında kullanılmaz. `SET TRANSACTION` ve izinli `SET CONSTRAINTS` işlem kontrolüdür, şema değişikliği değildir.
- İş anahtarıyla eşleştirme ilk sürümde etkin ve doğrulanmış unique constraint ile desteklenmelidir. Kimlik ve iş eşleştirme tuple'ının bütün kolonları NOT NULL tanımlı olmalıdır.
- PK, unique, eşleştirme anahtarı ve takip edilen FK kolonları ilk sürümde maskelenemez veya dışlanamaz.
- PK ve başkalarının referans verdiği unique iş anahtarları UPDATE ile değiştirilmez.
- COMMIT_UNKNOWN durumunda otomatik tekrar yükleme yapılmaz.
- DOC-STD-001 uygulanır. Yeni kaynakların görevi sade Türkçeyle açıklanır. Java açıklamalarında `@author Mehmet KARACAN` ve gerçek ilk yazım günü için `Date` kullanılır. Plan tarihi gelecekte yazılacak dosyalara otomatik kopyalanmaz.

## Review Focus

1. Aynı PK'nin farklı iş kaydını göstermesi veya unique anahtarların farklı satırlara gitmesi. Yanlış satır güncellenmemeli. Görev 5 ve 6.
2. Birleşik FK, FK'nin unique anahtara gitmesi ve parent anahtarının child PK'nin parçası olması. Tüm bağlı anahtarlar yeniden türetilmeli. Görev 7.
3. Trigger'ın ID'yi değiştirmesi veya bağımsız yan etki üretmesi. Gerçek ID alınmalı, rollback kapsamı abartılmamalı. Görev 2, 7 ve 8.
4. Ön kontrol sonrası değişen hedef ve commit yanıtının kaybolması. Eski karar sessizce uygulanmamalı ve otomatik tekrar yapılmamalı. Görev 8 ve 9.
5. Paket kırpılması, yanlış alıcı, başka paketin parçası ve sıkıştırma boyutu saldırısı. İş DML'inden önce reddedilmeli. Görev 4 ve 11.

## 1. Depo ve dosya düzeni

Mevcut uygulama deposu verilmemiştir. Aşağıdaki yollar gelecekte oluşturulacak depo içindir, bu çalışma alanında oluşturulmuş kaynak dosyaları değildir. Var olan bir depoda uygulanırsa önce yapı eşlenir, körlemesine ikinci proje kurulmaz.

```text
pom.xml
mvnw.cmd
.mvn/wrapper/
src/main/java/datatransfer/
  model/          Ortak tipler ve sürümlü sözleşmeler
  profile/        Profil doğrulaması
  oracle/         Metadata, tutarlı okuma ve Oracle bağlantısı
  selection/      İlişki yolu ve seçilen kayıtlar
  codec/          Oracle değerlerinin kayıpsız gösterimi
  archive/        Paket, manifest, JWE ve JWS
  conflict/       Hedef eşleştirme ve kolon farkları
  decision/       Karar ve bağımlılık doğrulaması
  mapping/        ID üretimi ve referans dönüşümü
  execution/      Tek transaction uygulama
  recovery/       Şifreli journal ve uzlaştırma
  sqlclient/      Sınırlı SQL*Plus/SQLcl betik üretimi
  cli/            Operatör komutları
src/main/resources/schema/
src/test/java/datatransfer/
src/test/resources/oracle/
docs/operations/
```

Test fixture'ları yalnız izole geliştirme veritabanında tablo ve trigger oluşturabilir. Ürün hesabı ve dağıtım paketi bu DDL betiklerini kullanamaz. Kaynak test verisi yapaydır. Gerçek müşteri verisi fixture olarak alınmaz.

## 2. Ortak sözleşmeler

Her public model ayrı Java dosyasıdır. Alan adları ve JSON anahtarları İngilizcedir. Aşağıdaki tipler görevler arasında ortak kullanılır:

| Tip | Temel içerik |
| --- | --- |
| `Profile` | Sürüm, roots, relations, columns, matchRules, idStrategies, limits |
| `TargetIdentity` | Servis/PDB/schema bilgileri ve doğrulama özeti |
| `TableId` | Owner ve tablo adı |
| `KeyTuple` | Sıralı kolon adları ve tipli değerler |
| `SourceRowId` | Kaynak kimliği, TableId ve KeyTuple |
| `RowEnvelope` | SourceRowId, tipli kolon değerleri ve LOB referansları |
| `MetadataSnapshot` | Kolonlar, anahtarlar, indeksler, trigger ve üretim özellikleri |
| `SelectionResult` | Seçilen anahtarlar, izlenen yollar, SCN ve satır okuyucu |
| `VerifiedPackage` | Paket kimliği, manifest, şifreli parça indeksleri ve doğrulama sonucu |
| `Preview` | Hedef kimliği, eşleşme adayları, farklar ve ön görüntüler |
| `DecisionSet` | Kayıt bazlı kararlar ve açık kolon seçimleri |
| `ExecutionPlan` | Paket/profil/karar hash'leri, hedef, sıralı işlemler ve beklenen ön koşullar |
| `KeyMapping` | Kaynak kayıt, hedef anahtar ve referans verilen diğer unique değerler |
| `RunState` | Tasarımdaki durum enum'u |
| `RunJournal` | Şifreli olay ve mapping yazımı için arayüz |

`VerifiedPackage`, `SelectionResult` ve Oracle oturumları kapatılabilir kaynaklardır. Plan veya paket, yürütülebilir SQL taşımaz. SQL yalnız uygulamanın doğrulanmış metadata ve işlemlerinden üretilir.

Arayüzlerde kullanılan yardımcı tiplerin sahipliği de aşağıdaki şekilde sabitlenir. Her biri ilgili görevin paketinde ayrı dosyada tanımlanır, diğer görevler aynı tipi kullanır.

| Görev | Yardımcı tipler ve zorunlu içerik |
| --- | --- |
| 1 | `ValidationResult`: hata listesi ve geçerli durumu. `OracleValue`: Oracle tip kimliği, null durumu ve kayıpsız değer |
| 2 | `ConnectionProfile`: bağlantı adresi, schema, TLS ayarı ve credential referansı. `OracleSession`: bağlantı ve oturum kapatma. `CapabilityReport`: destek durumu ve engeller. `ColumnMetadata`: Oracle tipi, nullability, precision, scale, üretim ve uzunluk bilgisi |
| 3 | `EncodedValue`: tip etiketi, değer veya LOB referansı. `BindValue`: JDBC tipi ve kayıpsız bind değeri |
| 4 | `RecipientKey`, `SigningKey`: güvenilir anahtar referansı ve kimliği. `PackageDescriptor`: paket kimliği, yol, hash ve sayımlar |
| 5 | `MatchCandidate`: hedef anahtar, eşleşen kural ve ön görüntü. `MatchResolution`: NONE, VERIFIED veya AMBIGUOUS durumu ve adayları |
| 7 | `PlannedInsert`: kaynak satır, hedef tablo ve ID stratejisi. `AllocationResult`: ayrılmış anahtar veya PENDING_RETURNING durumu. `TargetRow`: dönüştürülmüş kolonlar ve hedef kimlik. `OrderedOperations`: sıralı işlemler ve döngü grupları |
| 8 | `RunEvent`: runId, sıra, durum, hedef, plan hash'i ve şifreli payload. `ApplyResult`: runId, RunState ve sonuç sayımları. `VerificationResult`: beklenen ve gerçekleşen farklar |
| 9 | `RecoverableRun`: kimlikler, son durum, mapping ve ön/son görüntüler. `ReconciliationReport`: gözlem durumu, kanıt ve çözülmemiş kayıtlar |
| 10 | `ScriptArtifact`: plan hash'i, script içeriği, beklenen adım sayısı ve çalışma işareti. `ClientExecutable`: doğrulanmış istemci yolu, tür ve sürüm |
| 11 | `RunId`: yerel işlem kimliği. `CleanupPlan`: seçilmiş terminal çalışma kimlikleri ve izinli mutlak yollar. `CleanupResult`: silinenler ve hatalar |

## 3. Görevler

### Görev 1: Çalışma iskeleti ve profil sözleşmesi

**Files:** `pom.xml`, `mvnw.cmd`, `.mvn/wrapper/`, `src/main/java/datatransfer/model/` altındaki ortak tipler, `src/main/java/datatransfer/profile/ProfileValidator.java`, `src/main/resources/schema/profile-v1.json`, `src/test/java/datatransfer/profile/ProfileValidatorTest.java`.

**Interfaces:** `ProfileValidator.validate(Profile profile): ValidationResult`. ValidationResult, hata kodu ve alan yolunu içerir. Ortak tiplerin kesin alanları bu görevde derlenebilir sözleşmeye dönüşür.

- [x] Java 21, hedef Oracle 19c ve seçilen JDBC sürümü için uyumluluk kaydı hazırla. Maven, runtime ve kütüphane sürümlerini sabitle. Runtime dağıtım lisanslarını kaydet.
- [ ] `rejectsRawSql`, `rejectsMissingStableKey`, `rejectsNullableUniqueIdentity`, `rejectsMaskedOrExcludedKey`, `rejectsUnknownProfileVersion`, `enforcesDefaultLimits` testlerini yaz ve uygulama eksikliği nedeniyle başarısız olduğunu doğrula.
- [x] Model tiplerini ve validator'ı uygula. İzinli filtre AST'sini, tipli anahtar eşitliğini ve sürüm reddini tanımla.
- [x] `./mvnw.cmd -Dtest=ProfileValidatorTest test` çalıştır. Bütün testler geçmeli, 100.000 kayıt ve 1 GiB limitleri sözleşmede görünmeli.
- [x] DOC-STD-001 açıklamalarını kontrol et ve yalnız bu görevin değişikliklerini commit et.

### Görev 2: Oracle yetenek ve metadata keşfi

**Files:** `src/main/java/datatransfer/oracle/OracleConnector.java`, `OracleMetadataReader.java`, `OracleCapabilities.java`, `src/test/java/datatransfer/oracle/OracleMetadataIT.java`, `src/test/resources/oracle/metadata-fixture.sql`.

**Interfaces:** `OracleConnector.open(ConnectionProfile profile): OracleSession`. `OracleMetadataReader.inspect(OracleSession session, Profile profile): MetadataSnapshot`. `OracleCapabilities.check(MetadataSnapshot metadata, Profile profile): CapabilityReport`.

- [ ] Yetkisiz tablo, birleşik FK sırası, unique referansı, quoted identifier, identity, PK değiştiren trigger, görünmeyen metadata ve desteklenmeyen tip senaryolarını fixture'a ekle.
- [ ] `discoversCompositeForeignKey`, `rejectsUnknownTriggerPolicy`, `rejectsUnsupportedType`, `doesNotRequireCreatePrivileges` testlerini yaz. Ürün hesabına CREATE yetkisi verme.
- [x] Metadata okuyucuyu ve target identity doğrulamasını uygula. Parolayı gizli giriş veya mevcut credential store üzerinden al. Sertifika doğrulamasını kapatan bağlantı seçeneği ekleme.
- [x] `./mvnw.cmd -Poracle-it -Dit.test=OracleMetadataIT verify` çalıştır. Gerçek Oracle bağlantısı yoksa test skip sonucu kabul kanıtı sayılmamalı.
- [x] Sürüm ve yetki matrisiyle birlikte commit et.

### Görev 3: Tutarlı kayıt seçimi ve veri kodlama

**Files:** `src/main/java/datatransfer/selection/SelectionPlanner.java`, `RelationWalker.java`, `src/main/java/datatransfer/oracle/OracleSnapshotReader.java`, `src/main/java/datatransfer/codec/OracleValueCodec.java`, `src/test/java/datatransfer/selection/SelectionIT.java`, `src/test/java/datatransfer/codec/OracleValueCodecIT.java`.

**Interfaces:** `SelectionPlanner.select(OracleSession source, Profile profile, MetadataSnapshot metadata): SelectionResult`. `OracleValueCodec.encode(OracleValue value): EncodedValue`. `OracleValueCodec.decode(EncodedValue value, ColumnMetadata target): BindValue`.

- [x] İki sipariş, aynı müşterinin üçüncü siparişi ve ortak ürün içeren fixture oluştur. Sadece seçilmiş siparişlerin gelmesini test et.
- [ ] `keepsPathScopedTraversal`, `deduplicatesSharedParent`, `usesOneScn`, `failsWhenUndoUnavailable`, `roundTripsSupportedOracleTypes`, `distinguishesNullAndEmptyLob` testlerini yaz ve başarısızlığı doğrula.
- [x] Anahtar bazlı dolaşımı, aynı SCN okumasını, açık limitleri ve tipli NDJSON kodlamasını uygula. LOB içeriğini parça referanslarıyla taşı. Anahtar olmayan alanları seçimden sonra paketlemeden önce maskele. `previewUsesMaskedPayload` testiyle sonraki karşılaştırmanın aynı değeri kullandığını doğrula.
- [x] `./mvnw.cmd -Poracle-it "-Dit.test=SelectionIT,OracleValueCodecIT" verify` çalıştır. Hassas sayı, Türkçe metin, timestamp hassasiyeti ve 64 MiB LOB sınırı kontrol edilmeli.
- [x] Desteklenen tip tablosunu güncelle ve commit et.

### Görev 4: Şifreli paket ve güvenilir anahtar seçimi

**Files:** `src/main/java/datatransfer/archive/PackageWriter.java`, `PackageVerifier.java`, `KeyProvider.java`, `ManifestCodec.java`, `src/test/java/datatransfer/archive/PackageSecurityTest.java`.

**Interfaces:** `PackageWriter.write(SelectionResult selection, RecipientKey recipient, SigningKey sender, Path output): PackageDescriptor`. `PackageVerifier.verify(Path archive, KeyProvider keys): VerifiedPackage`. Yerel journal aynı KeyProvider üzerinden ayrı operatör anahtarını kullanır.

- [x] `rejectsWrongRecipient`, `rejectsUnknownSigner`, `rejectsAlgorithmSubstitution`, `rejectsMissingDuplicateAndMixedChunks`, `rejectsPathTraversal`, `boundsDecompression`, `changesKeyForEveryChunk` testlerini yaz.
- [x] İzinli JWE/JWS algoritmaları, 4 MiB açılmış parça sınırı, 8 MiB manifest sınırı, 8.192 kapsayıcı giriş sınırı, şifreli manifest ve güvenilir anahtar kayıtlarını uygula. Özel kriptografi ilkeli yazma.
- [x] İmza ve bütünlük doğrulaması tamamlanmadan VerifiedPackage üretilemediğini test et. Paket değişirse sonradan okunan parçayı da reddet.
- [x] `./mvnw.cmd -Dtest=PackageSecurityTest test` çalıştır. Her bozuk paket senaryosunda hedef DML çağrısı sayısı sıfır olmalı.
- [x] Anahtar kaybı, rotasyon ve eski paket açma senaryolarını belgeleyip commit et.

### Görev 5: Hedef karşılaştırma ve çakışma raporu

**Files:** `src/main/java/datatransfer/conflict/ConflictScanner.java`, `MatchResolver.java`, `ColumnDiff.java`, `src/test/java/datatransfer/conflict/ConflictScannerIT.java`.

**Interfaces:** `ConflictScanner.preview(OracleSession target, VerifiedPackage source, Profile profile, MetadataSnapshot metadata): Preview`. `MatchResolver.resolve(SourceRowId source, List<MatchCandidate> candidates): MatchResolution`.

- [x] `samePkDifferentBusinessRecordIsNotReusable`, `uniqueKeysPointToDifferentRows`, `twoSourceRowsCannotMergeImplicitly`, `newIdDoesNotHideUniqueCollision`, `databaseComparisonRulesAreUsed` testlerini yaz.
- [x] Oracle üzerinde PK, unique ve izinli iş anahtarı aday sorgularını uygula. Hedef tipine dönüşümden sonra çakışmaları değerlendir.
- [x] Ön görüntü, hedef kimliği ve metadata özetini Preview'a bağla. Genel raporda hassas değerleri maskele, yetkili ayrıntıyı oturumla sınırla.
- [x] `./mvnw.cmd -Poracle-it -Dit.test=ConflictScannerIT verify` çalıştır. Ön kontrol sırasında iş DML'i ve sequence NEXTVAL çağrısı olmamalı.
- [x] Çakışma durumları ve örnek raporu belgeleyip commit et.

### Görev 6: Kararlar ve bağımlılık etkisi

**Files:** `src/main/java/datatransfer/decision/DecisionPlanner.java`, `DependencyValidator.java`, `DecisionCodec.java`, `ExecutionPlan.java`, `src/test/java/datatransfer/decision/DecisionPlannerIT.java`, `DecisionCodecTest.java`.

**Interfaces:** `DecisionPlanner.build(Preview preview, DecisionSet decisions, Profile profile, VerifiedPackage source): ExecutionPlan`. `DependencyValidator.validate(DependencyGraph graph, Map<SourceRowId, RowDecision> decisions): ValidationResult`. `DecisionCodec.write(DecisionSet decisions, OutputStream output, long maxBytes)` ve `read(InputStream input, long maxBytes): DecisionSet` yalnız akış dönüşümü yapar. Kalıcı karar akışı şifreli journal içinde saklanır.

Uygulama kararı: Eşleşmeyen kaynak satırların ilişki değerleri önizlemede bulunmadığından planlayıcı doğrulanmış paketi doğrudan tüketir. Bağımlılık doğrulaması plan oluşmadan çalışır. Bu nedenle doğrulayıcıya henüz üretilmemiş plan yerine grafik ve kararlar verilir.

- [x] `skipReuseRequiresVerifiedMatch`, `skipExcludeRecomputesDependencies`, `sharedParentIsNotBlindlyExcluded`, `nullOverwriteRequiresExplicitChoice`, `cannotUpdateReferencedKey`, `changedDecisionInvalidatesPlan` davranışlarını birim ve canlı planlayıcı testlerinde doğrula.
- [x] Beş iç kararı uygula. Atlamanın iki sonucunu karar sözleşmesinde ayır. Çözülmemiş kayıt veya FK varken plan üretme. Operatör arayüzündeki gösterim Görev 11 kapsamındadır.
- [x] UPDATE kolon seçimini, FK değişikliği etkisini, hedef kimliği ve paket/profil/karar hash bağını uygula.
- [x] `./mvnw.cmd -Poracle-it -Dit.test=DecisionPlannerIT verify` ve `./mvnw.cmd test` çalıştır. Yanlış hedef kimliğiyle karar planı kullanılamamalı. Sürüm, boyut, bozuk içerik ve karar akışı sınırlarını `DecisionCodecTest` ile doğrula.
- [x] Karar dosyası sürümünü ve doğrulama kurallarını belgeleyip commit et.

### Görev 7: ID üretimi, referans dönüşümü ve döngüler

**Files:** `src/main/java/datatransfer/mapping/KeyMappingStore.java`, `KeyAllocator.java`, `ReferenceRewriter.java`, `OracleInsertWriter.java`, `DependencyOrder.java`, `ConstraintDeferral.java`, `src/test/java/datatransfer/mapping/KeyMappingIT.java`, `GeneratedKeyIT.java`, `DependencyOrderIT.java`.

**Interfaces:** `KeyMappingStore(ExecutionPlan plan)` kapsamı sabitler. `KeyAllocator(OracleSession target, KeyMappingStore mappings)` canlı metadata denetimini yapar. `KeyAllocator.allocate(SourceRowId source): AllocationResult` bağımsız değerleri ayırır. Sonradan üretilen kolonlar `AllocationResult.pendingColumns` içinde bekler. `KeyMappingStore.record(KeyMapping mapping): void`. `ReferenceRewriter.rewrite(RowEnvelope row, KeyMappingStore mappings): TargetRow`. `OracleInsertWriter.insert(TargetRow row, KeyMappingStore mappings, LobSource source): TargetRow` tek INSERT sonucunu döndürür ve eşlemeyi kaydeder. `DependencyOrder.order(ExecutionPlan plan): OrderedOperations`. `ConstraintDeferral.defer()` ve `validate()` yalnız belirlenmiş mevcut FK'ların transaction içindeki zamanını değiştirir.

Uygulama kararı: Canlı metadata her satır için yeniden okunmaz. Tahsisçi ve yazıcı tek oturuma bağlanır ve ilk işlemden önce planın hedefini doğrular. Transaction yöneticisi son kapsam, kilit ve eşzamanlılık denetimlerini ayrıca yapar. Tahsis ve tek kayıt yazıcısı commit yetkisini üstlenmez. `WRITTEN` durumu commit kanıtı değildir.

- [x] `remapsAllChildren`, `remapsCompositePrimaryAndForeignKeys`, `mapsReferencedUniqueTuple`, `usesActualTriggerGeneratedId`, `blocksUnallocatableCompositeKey`, `supportsOnlyPreallocatableDeferrableCycles` testlerini yaz.
- [x] Sequence tahsisini ve PRESERVE denetimini uygula. Identity/trigger satırlarında gerçek RETURNING sonucunu kaydet. Bu kayıtlar için JDBC batch kullanma. `returnsGeneratedKeyWithTemporaryLobBind` testiyle JDBC geçici LOB locator yolunu gerçek Oracle'da doğrula. Geçici LOB kaynaklarını finally bloğunda serbest bırak. Desteklenmeyen kombinasyonda EMPTY_BLOB ve ikinci UPDATE yoluna geçme.
- [x] Satır grafiği ve döngü gruplarını hesapla. Desteklenen döngülerin anahtarlarını önce ayır, yalnız mevcut ilgili deferrable constraint'leri ertele.
- [x] `./mvnw.cmd -Poracle-it -Dit.test=KeyMappingIT verify` çalıştır. Bütün child FK'ları doğru hedef anahtarı göstermeli, mevcut hedef çocukları değişmemeli.
- [x] Eşleme örneklerini ve sequence boşluğu davranışını belgeleyip commit et.

### Görev 8: Şifreli journal ve tek transaction uygulama

**Files:** `src/main/java/datatransfer/recovery/EncryptedRunJournal.java`, `src/main/java/datatransfer/execution/ApplyEngine.java`, `TargetVerifier.java`, `src/test/java/datatransfer/execution/ApplyEngineIT.java`.

**Interfaces:** `RunJournal.appendDurable(RunEvent event): void`. `ApplyEngine.apply(OracleSession target, ExecutionPlan plan, VerifiedPackage source, RunJournal journal, LocalRunGuard guard): ApplyResult`. `TargetVerifier(session, plan).verify(TargetRow expected): Map<String, EncodedValue>`. Motor bütün son görüntülerin özetini ayrıca yeniden kontrol eder.

- [x] Önizleme sonrası değişim, gerçek unique yarışı, beklenmeyen satır sayısı, günlük hatası, LOB ve FK doğrulaması, ürün akışında DDL olmaması davranışlarını ApplyEngineIT ve bağlı canlı fixture testlerinde doğrula.
- [x] Yerel işlem kilidi, şifreli journal ve durable yazım sözleşmesini uygula. PREVIEWED, DECIDED ve anahtar tahsis olaylarını hedef DML'den önce bağla.
- [x] SERIALIZABLE tek oturum, deterministik kilit sırası, 30 saniye kilit bekleme sınırı, snapshot yeniden kontrolü ve autocommit kapalı DML uygula. ORA-08177 ve ORA-00001 için otomatik tekrar yapma.
- [x] Commit öncesi gerçek anahtarlar, ön/son görüntüler ve READY_TO_COMMIT olayını kalıcı yaz. Hedef doğrulaması sonrası commit et. Onaylı yan etki politikası olmayan trigger için başlamadan dur.
- [x] ApplyEngineIT hedefli koşumunu ve ardından temiz `./mvnw.cmd -Poracle-it clean verify` regresyonunu çalıştır. Hata senaryolarında iş satırlarının ön durumu korundu. Sequence tüketiminin geri dönmediği ayrı assertion ile doğrulandı. Sonucu belgeleyip commit et.

Uygulama kararı: Yerel kilit yürütücüye açık parametre olarak verilir. Tek kayıt doğrulaması gerçek son değerleri döndürür, motor tam planın son görüntülerini ayrıca karşılaştırır. UPDATE trigger üretimi için ayrı `targetGeneratedOnUpdate` izni kullanılır. Tam regresyon 166 birim ve 167 canlı Oracle testiyle geçti. Ayrıntılı kanıt ve sınırlar ilerleme belgesindedir.

### Görev 9: Çökme, belirsiz commit ve yeniden çalıştırma

**Files:** `src/main/java/datatransfer/recovery/RunRecovery.java`, `Reconciler.java`, `src/test/java/datatransfer/recovery/RecoveryIT.java`.

**Interfaces:** `RunRecovery.load(Path encryptedJournal, KeyProvider keys): RecoverableRun`. `Reconciler.inspect(OracleSession target, RecoverableRun run): ReconciliationReport`. Rapor OBSERVED_BEFORE, OBSERVED_AFTER veya AMBIGUOUS olabilir, gözlenen son durum tek başına commit tarihçesinin kanıtı sayılmaz.

- [x] DML öncesi, DML sonrası, COMMIT gönderimi ve COMMIT yanıtı sonrası kesinti noktaları için test oluştur.
- [x] Belirsiz commit için tekrar çalışmama, terminal olmayan READY_TO_COMMIT, açık APPLYING, rollback sonrası yeni plan, eski claim engeli ve belirsiz uzlaştırma davranışlarını RunRecoveryTest, LocalRunGuardTest, RecoveryIT ve ApplyEngineIT ile doğrula.
- [x] COMMIT_UNKNOWN geçişini ve salt okunur uzlaştırmayı uygula. Eşleme olmadan yeni ID üreterek devam etme. Journal kaybı veya başka bilgisayardan yeniden çalıştırma için güvence sınırını raporla.
- [x] RecoveryIT hedefli koşumlarını ve temiz `./mvnw.cmd -Poracle-it clean verify` regresyonunu çalıştır. Gerçek Oracle commit sonrasında JDBC yanıtı hata olarak enjekte edildi. Salt mock sonucu kabul kanıtı sayılmadı.
- [x] Commit sonrası geri dönüşün ayrı plan gerektirdiğini işletim kılavuzuna yaz ve commit et.

Uygulama kararı: RecoverableRun ön/son görüntülerde kolon başına tipli özet saklar, gerçek değerler şifreli günlükte kalır. Tam günlük taraması bitmeden sonuç verilmez. Reconciler gözlemi tek SCN üzerinden yapar ve günlük durumunu değiştirmez. Tam regresyon 175 birim ve 180 canlı Oracle testiyle geçti. Operatör komutları ve bütün ürün kabulü Görev 11 kapsamındadır.

### Görev 10: SQL*Plus ve SQLcl uyumluluk yolu

**Files:** `src/main/java/datatransfer/sqlclient/SqlScriptRenderer.java`, `SqlClientCapabilities.java`, `SqlClientRunner.java`, `src/test/java/datatransfer/sqlclient/SqlClientIT.java`, `docs/operations/sql-client-mode.md`.

**Interfaces:** `SqlClientCapabilities.check(ExecutionPlan plan, MetadataSnapshot metadata): CapabilityReport`. `SqlScriptRenderer.render(ExecutionPlan plan, KeyMappingStore fixedMappings, VerifiedPackage source): ScriptArtifact`. `SqlClientRunner.run(ClientExecutable client, ScriptArtifact script, RunJournal journal): ApplyResult`.

- [x] `rejectsLobsIdentityAndKeyChangingTriggers`, `rejectsCycles`, `handlesQuotesAmpersandsAndUnicode`, `failsOnChangedTarget`, `rollsBackOnIntermediateBlockFailure`, `sp2ErrorPreventsCommit`, `missingReadyMarkerPreventsCommit`, `doesNotReapplyCompletedInsertPlan` senaryolarını yaz.
- [x] Sadece doğrulanmış skaler tipleri destekle. Oracle literal üretiminde açık format ve NLS bağımsız gösterim kullan. SQL*Plus substitution'ı kapat. Statement ve literal byte sınırlarını doğrula.
- [x] Sequence anahtarlarını hedefte ayır ve mapping'i durable kaydet. Betiğe özel anahtar veya parola koyma. Tek oturum, SERIALIZABLE, ön kontrol, kilit ve rollback davranışını tam özellikli yolla eşleştir. Betiğin kendi başına COMMIT veya başarılı EXIT çalıştırmasını engelle. Runner, SP2/ORA/PLS hatası yoksa, son kontroller geçerse ve hazır işareti doğrulanırsa journal'a durable kayıt yazdıktan sonra aynı oturuma COMMIT göndersin. Runner bağlantı kesintisini görev 9'daki durum kurallarıyla ele alsın.
- [x] `./mvnw.cmd -Psqlclient-it -Dit.test=SqlClientIT verify` çalıştır. Aynı planı ayrı fixture hedeflerinde SQL*Plus ve SQLcl ile uygula, sonuçları karşılaştır. İstemci yoksa destek doğrulanmış sayılmamalı.
- [x] Açık SQL dosyasının erişim ve saklama koşulunu, elle çalıştırmada journal/commit belirsizliğini belgeleyip commit et.

### Görev 11: Operatör akışı, dağıtım ve kabul

**Files:** `src/main/java/datatransfer/cli/Main.java`, `TransferCommands.java`, `ConflictConsole.java`, `src/main/java/datatransfer/recovery/WorkspaceCleanup.java`, `src/test/java/datatransfer/cli/OperatorWorkflowIT.java`, `docs/operations/operator-guide.md`, `docs/operations/compatibility.md`, `docs/operations/key-management.md`, `docs/operations/recovery.md`.

**Interfaces:** CLI alt komutları inspect, export, verify, preview, decide, apply, render-sql, reconcile, report ve cleanup olur. Her komut ilgili servis sözleşmesini çağırır. `WorkspaceCleanup.plan(List<RunId> selectedRuns): CleanupPlan` yalnız terminal çalışmalar için silinecek yolları döndürür. `WorkspaceCleanup.execute(CleanupPlan plan): CleanupResult` çalışma klasörü sınırı ve seçim kontrolüyle siler. Başarı kodu 0, doğrulama engeli 2, uygulama hatası 3 ve belirsiz sonuç 4 olarak ayrılır.

- [x] Baştan sona seçili sipariş senaryosunu kur. Her çakışma kararı, yanlış hedef, bozuk paket, kesinti ve yerel journal kaybını senaryoya ekle.
- [ ] `requiresConcretePlanBeforeApply`, `noSensitiveValuesInLogs`, `runsWithoutInstalledJava`, `runsWithNoCreatePrivileges`, `obeysMemoryAndInputLimits`, `cleanupNeverDeletesUnresolvedRunsOrKeys` testlerini yaz.
- [x] Maskeli rapor, açık karar seçimi ve hedef özeti sun. Çözülmemiş sorun varken apply komutunu engelle. Runtime dahil taşınabilir dağıtım üret.
- [x] `./mvnw.cmd verify`, `./mvnw.cmd -Poracle-it verify` ve `./mvnw.cmd -Psqlclient-it verify` çalıştır. Destek matrisindeki gerçek sürüm ve koşum sonuçlarını kaydet. Şifreleme ve karar motoruna bağımsız kod incelemesi yaptır.
- [ ] Tasarımdaki 12 kabul koşulunu kanıta bağla. Dağıtım hash'i, bağımlılık listesi, operatör ve kurtarma rehberleriyle sürüm adayı oluştur. Geliştirme tamamlandı beyanı yalnız bu koşumlar sonrası yapılır.

Uygulama durumu: Operatör komutları, gerçek konsolda açık karar ve runtime içeren geliştirme dağıtımı uygulandı. 2026-11-16 tarihinde dördüncü pakette on beş ayrı süreç ve ardından iki fiziksel kesinti senaryosu geçti. Son test günlük kaybında korunan claim ile tekrar engelini de doğruladı. Bu geliştirme artifact'ı sürüm adayı değildir. Düşük yetkili hesap, gerçek TCPS, hacim ve son kaynaklardan artifact kabulü açık kalır. Ayrıntılı kanıt [ilerleme kaydında](../implementation-progress.md) ve [kabul tablosundadır](../operations/acceptance-status.md).

## 4. Bağımlılıklar ve teslim dilimleri

| Dilim | Görevler | Gösterilebilir sonuç |
| --- | --- | --- |
| A | 1, 2, 3, 4 | Kaynaktan seçili ve tutarlı şifreli paket çıkarma, paketi doğrulama |
| B | 5, 6 | Hedef çakışma raporu, kayıt bazında karar ve bağımlılık önizlemesi |
| C | 7, 8, 9 | Doğru ID eşlemesiyle yükleme ve kesinti yönetimi |
| D | 10, 11 | Mevcut SQL istemcileriyle sınırlı çalışma ve operatör dağıtımı |

Görev 5 paket ve metadata sözleşmelerine, görev 7 karar planına, görev 8 eşleme ve journal'a bağımlıdır. Görev 10, görev 8'in transaction davranışını yeniden kullanır. Görev 11'deki dağıtım ve tam kabul bitmeden ilk sürüm tamamlanmış sayılmaz.

Gerçek tablo yapısı ve Oracle sürümü görülmeden takvim garantisi verilmez. İlk iki görevden sonra iş miktarı yeniden ölçülür. Yüksek LOB hacmi, çok sayıda trigger veya kayıt döngüsü kapsamı etkileyen başlıca etkenlerdir.

## 5. Plan kontrolü ve uygulama başlangıcı

Tasarım bölümleri görevlerle eşlenmiştir: kapsam ve adaptörler 1-2, ilişki seçimi ve tipler 3, paket güvenliği 4, çakışmalar 5-6, anahtar eşleme 7, transaction 8, tekrar çalışma 9, SQL istemcisi 10, operatör akışı ve kabul 11.

Plan yazılırken birim testi veya veritabanı testi çalıştırılmamıştır. Yukarıdaki komutlar gelecekte kurulacak depoya aittir. Belgelerde belirtilen özellikler çalışan ürün olarak sunulmamaktadır.

Bağımsız tasarım incelemesindeki nullable unique anahtar, anahtar maskelemesi, READY_TO_COMMIT çökme penceresi, LOB ile RETURNING, SQL*Plus SP2 hatası ve çözülmemiş journal temizliği bulguları tasarıma ve ilgili görev testlerine işlenmiştir. Belge bağlantıları, 11 görev ve 55 kontrol adımı yapısal olarak kontrol edilmiştir. Bu kontrol gerçek uygulama kabulünün yerine geçmez.

Uygulamaya geçişte önce gerçek Oracle/RU ve istemci sürümleri, örnek tablo DDL'leri, ID üretimi, trigger politikaları, izinli iş anahtarları ve operatör erişim koşulları alınır. Tasarım önerileri onaylandıktan sonra seçilen depoda görev sırasıyla geliştirme yapılır. Bu planın teslimi kaynak kod geliştirme, ortam kurulumu veya veri taşıma yetkisi olarak yorumlanmaz.

## 6. 2026-11-16 kanıt denetimi

İlk beş görevde güncellenmemiş kontrol kutuları mevcut kaynak, test koşumları ve commitler üzerinden gözden geçirildi. Toplam 55 kontrolün 49'u doğrulandı. 1.2 ve 3.2 için ilk başarısız test koşumunun kaydı bu denetimde bulunmadı. 2.1 ve 2.2 gerçek erişim reddi ve ayrı CREATE yetkisiz hesap kanıtı açısından kısmi kalır. 11.2 ile 11.5 son kabul kapıları açıktır. Bütün eşlemeler ve sınırlar [kanıt denetimindedir](../operations/implementation-audit.md). İşlevin mevcut olması geçmişte tutulmayan çalışma kaydının yerine geçmez.
