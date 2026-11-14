package datatransfer.recovery;

import datatransfer.archive.KeyProvider;
import datatransfer.decision.RowDecision;
import datatransfer.mapping.*;
import datatransfer.model.SourceRowId;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/**
 * Oracle Data Transfer kapalı günlüğünü imza, zincir, karar bağı ve olay sırası doğrulamasından sonra yükler.
 * Bütün tarama bitmeden sonuç vermez. SQL, yeni anahtar tahsisi, dosya yazımı veya tekrar uygulama yapmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class RunRecovery {
    /** Salt okunur kilit altında tam dosyayı doğrular. Geçersiz son çerçeve varsa önceki geçerli kısmı sonuç olarak vermez. */
    public RecoverableRun load(Path encryptedJournal,KeyProvider keys)throws IOException {
        var replay=new Replay();var result=JournalFrameFile.scan(encryptedJournal,keys,replay::accept);
        if(replay.binding==null||result.frameCount()==0)throw new IOException("Kurtarma günlüğünün başlangıç kaydı eksik.");
        return new RecoverableRun(replay.binding,replay.machine.state(),replay.decisions,replay.allocations,replay.mappings,replay.fixed,replay.before,replay.after,result.frameCount(),result.lastHash());
    }
    /**
     * Doğrulama sırasında yalnız sınırlı kayıt kapsamını, anahtarları ve kolon özetlerini biriktirir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class Replay {
        private final RunEventCodec codec=new RunEventCodec();
        private RunBinding binding;private RunJournalState machine;
        private final Map<SourceRowId,RowDecision> decisions=new LinkedHashMap<>();
        private final Map<SourceRowId,AllocationResult> allocations=new LinkedHashMap<>();
        private final Map<SourceRowId,KeyMapping> mappings=new LinkedHashMap<>();
        private final Map<SourceRowId,KeyMapping> fixed=new LinkedHashMap<>();
        private final Map<SourceRowId,RecoveryImage> before=new LinkedHashMap<>(),after=new LinkedHashMap<>();
        void accept(JournalContext context,byte[] bytes)throws IOException {
            var event=codec.decode(bytes);
            if(context.sequence()==0) {
                if(!(event instanceof RunEvent.Header header)||!header.binding().runId().equals(context.runId()))throw invalid();
                binding=header.binding();machine=new RunJournalState(binding);return;
            }
            if(binding==null||event instanceof RunEvent.Header)throw invalid();machine.check(event).run();
            if(event instanceof RunEvent.Decisions group)group.rows().forEach(row->decisions.put(row.source(),row));
            else if(event instanceof RunEvent.Allocation allocation)allocations.put(allocation.allocation().source(),allocation.allocation());
            else if(event instanceof RunEvent.FixedMapping item)fixed.put(item.mapping().source(),item.mapping());
            else if(event instanceof RunEvent.BeforeImage image)before.put(image.source(),RecoveryImage.from(image.target(),image.values()));
            else if(event instanceof RunEvent.RowResult result){mappings.put(result.mapping().source(),result.mapping());after.put(result.mapping().source(),RecoveryImage.from(result.mapping().target(),result.values()));}
        }
        private IOException invalid(){return new IOException("Kurtarma günlüğünün kimliği veya olay sırası geçersiz.");}
    }
}
