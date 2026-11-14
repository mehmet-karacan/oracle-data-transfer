package datatransfer.recovery;

import datatransfer.decision.ExecutionPlan;
import datatransfer.decision.RowDecision;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Oracle Data Transfer planının sıralı kararlarını günlük olay sınırına uygun gruplarla kalıcı yazar.
 * Yarım kalmış günlük üzerinde devam etmez. Hedef bağlantısı veya iş verisi değiştirmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class JournalPlanWriter {
    /** Aynı planın kararları tamamlanınca DECIDED yazar. Önceden DECIDED olan aynı günlüğü yeniden yazmaz. */
    public void prepare(RunJournal journal,ExecutionPlan plan)throws IOException {
        journal.binding().requirePlan(plan);if(journal.state()==RunState.DECIDED)return;
        if(journal.state()!=RunState.PREVIEWED)throw new IOException("Günlük yeni plan hazırlama aşamasında değil.");
        var codec=new RunEventCodec();var group=new ArrayList<RowDecision>();long bytes=0;
        for(var row:plan.decisions().rows()) {
            int length=codec.encode(new RunEvent.Decisions(List.of(row))).length;
            if(!group.isEmpty()&&(group.size()>=1000||bytes+length>JournalCrypto.MAX_PLAIN_BYTES)) {journal.appendDurable(new RunEvent.Decisions(group));group.clear();bytes=0;}
            group.add(row);bytes+=length;
        }
        if(!group.isEmpty())journal.appendDurable(new RunEvent.Decisions(group));journal.appendDurable(new RunEvent.State(RunState.DECIDED));
    }
}
