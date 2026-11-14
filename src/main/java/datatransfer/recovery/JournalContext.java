package datatransfer.recovery;

import java.util.UUID;

/**
 * Oracle Data Transfer günlük çerçevesini çalışma kimliğine, sırasına ve önceki şifreli çerçeveye bağlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
record JournalContext(UUID runId,long sequence,String previousHash) {
    JournalContext {
        if(runId==null||sequence<0||sequence>=1_000_000||previousHash==null||!previousHash.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Günlük çerçeve bağlamı geçersiz.");
    }
}
