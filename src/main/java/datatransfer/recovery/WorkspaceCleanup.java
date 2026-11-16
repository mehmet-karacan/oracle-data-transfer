package datatransfer.recovery;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.archive.KeyProvider;
import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/**
 * Oracle Data Transfer terminal günlükleri için açık seçimli ve özet onaylı temizlik planı oluşturur.
 * Yalnız sabit günlük ve klasör işaretini siler. Alt klasör taramaz, anahtar veya çalışma hakkı kaydı silmez.
 * Silme geri alınamaz. İşletim sistemi hatasında kısmen silinmiş çalışma kimliği sonuçta belirtilir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class WorkspaceCleanup {
    private final OperatorWorkspace workspace;private final KeyProvider keys;
    /** Açılmış özel çalışma klasörünü ve günlük doğrulama anahtarlarını ödünç alır. Kapatma sorumluluğunu almaz. */
    public WorkspaceCleanup(OperatorWorkspace workspace,KeyProvider keys){this.workspace=Objects.requireNonNull(workspace);this.keys=Objects.requireNonNull(keys);}
    /** En fazla yüz farklı UUID için bütün günlükleri doğrular. Eksik, canlı, belirsiz veya ek dosyalı çalışma planlanmaz. */
    public CleanupPlan plan(List<UUID> selected)throws IOException {
        try {
            if(selected==null||selected.isEmpty()||selected.size()>100||selected.stream().anyMatch(Objects::isNull)||new HashSet<>(selected).size()!=selected.size())throw invalid();
            var snapshots=new ArrayList<Snapshot>();for(var id:selected.stream().sorted().toList())snapshots.add(snapshot(id));
            String scope=workspace.runs().toString();String hash=digest(new ObjectMapper().writeValueAsBytes(List.of(scope,snapshots)));
            return new CleanupPlan(this,scope,List.copyOf(snapshots),hash);
        }catch(IOException|RuntimeException failure){throw invalid();}
    }
    /** Somut plan özeti eşleşirse bütün seçimi yeniden doğrular, sonra yalnız bilinen üç yolu sırayla siler. */
    public CleanupResult execute(CleanupPlan plan,String confirmation)throws IOException {
        if(plan==null||plan.owner!=this||!plan.hash.equals(confirmation))throw invalid();
        var current=plan(plan.snapshots.stream().map(Snapshot::runId).toList());
        if(!current.hash.equals(plan.hash)||!current.scope.equals(plan.scope))throw invalid();
        var removed=new ArrayList<UUID>();
        for(var expected:plan.snapshots) {
            try {
                if(!expected.equals(snapshot(expected.runId())))throw invalid();
                var run=workspace.inspectRun(expected.runId());if(!expected.marker().equals(run.marker()))throw invalid();
                Files.delete(run.journal());Files.delete(run.directory().resolve(".odt-directory"));Files.delete(run.directory());removed.add(expected.runId());
            }catch(IOException|RuntimeException failure){return new CleanupResult(false,removed,expected.runId());}
        }
        return new CleanupResult(true,removed,null);
    }
    private Snapshot snapshot(UUID id)throws IOException {
        var location=workspace.inspectRun(id);requireContents(location.directory());String before=fileHash(location.journal());
        var run=new RunRecovery().load(location.journal(),keys);
        if(!run.binding().runId().equals(id)||run.state()!=RunState.COMMITTED&&run.state()!=RunState.ROLLED_BACK)throw invalid();
        if(!location.equals(workspace.inspectRun(id))||!before.equals(fileHash(location.journal())))throw invalid();requireContents(location.directory());
        return new Snapshot(id,location.marker(),before,Files.size(location.journal()),run.state());
    }
    private void requireContents(Path directory)throws IOException {
        try(var paths=Files.list(directory)) {
            var names=paths.limit(3).map(path->path.getFileName().toString()).collect(java.util.stream.Collectors.toSet());
            if(!names.equals(Set.of("journal.odtj",".odt-directory")))throw invalid();
        }
    }
    private String fileHash(Path path)throws IOException {
        long maximum=8L*1024*1024*1024,size=Files.size(path);if(size<24||size>maximum)throw invalid();
        var digest=sha256();long total=0;
        try(var input=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer=new byte[65536];int count;
            while((count=input.read(buffer))!=-1){total+=count;if(total>size)throw invalid();digest.update(buffer,0,count);}
        }
        if(total!=size)throw invalid();return HexFormat.of().formatHex(digest.digest());
    }
    private String digest(byte[] bytes){return HexFormat.of().formatHex(sha256().digest(bytes));}
    private MessageDigest sha256(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException failure){throw new IllegalStateException("SHA-256 kullanılamıyor.");}}
    private IOException invalid(){return new IOException("Temizlik seçimi, günlük durumu, klasör kapsamı veya onay özeti doğrulanamadı.");}
    /**
     * Yalnız bu temizleyicinin doğruladığı çalışma görüntülerini ve kullanıcı onayına sunulan özeti taşır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public static final class CleanupPlan {
        private final WorkspaceCleanup owner;private final String scope,hash;private final List<Snapshot> snapshots;
        private CleanupPlan(WorkspaceCleanup owner,String scope,List<Snapshot> snapshots,String hash){this.owner=owner;this.scope=scope;this.snapshots=snapshots;this.hash=hash;}
        /** Tekrar doğrulanacak seçimin ve şifreli dosya içeriklerinin ortak SHA-256 özetini verir. */
        public String hash(){return hash;}
        /** Açık veri veya anahtar değeri içermeyen silme listesini verir. */
        public List<RunSummary> runs(){return snapshots.stream().map(item->new RunSummary(item.runId(),item.state(),item.bytes())).toList();}
    }
    /**
     * Silinecek günlüğün çalışma kimliğini, terminal durumunu ve şifreli dosya boyutunu gösterir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public record RunSummary(UUID runId,RunState state,long journalBytes){}
    /**
     * Tam silinen çalışmalarla hata alınan çalışmayı ayırır. Kesilen çalışma kısmen silinmiş olabilir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public record CleanupResult(boolean complete,List<UUID> removedRuns,UUID interruptedRun){public CleanupResult{removedRuns=List.copyOf(removedRuns);}}
    /**
     * Silme onayını çalışma klasörü işaretine ve şifreli günlük içeriğine bağlayan dahili görüntüyü tutar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record Snapshot(UUID runId,String marker,String journalHash,long bytes,RunState state){}
}
