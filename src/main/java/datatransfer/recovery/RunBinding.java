package datatransfer.recovery;

import datatransfer.decision.DecisionHashes;
import datatransfer.decision.ExecutionPlan;
import datatransfer.decision.DecisionAction;
import datatransfer.model.TableId;
import datatransfer.oracle.OracleUpdatePolicy;
import datatransfer.model.TargetIdentity;
import datatransfer.model.TransferLimits;
import java.io.IOException;
import java.util.*;

/**
 * Oracle Data Transfer günlüğünü paket, hedef, profil, önizleme ve karar planının değişmez kimliklerine bağlar.
 * Bağlantı parolası veya özel anahtar taşımaz. Hash bağları canlı hedef kontrolünün yerine geçmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record RunBinding(int formatVersion,UUID runId,UUID packageId,String packageHash,String profileHash,String previewHash,
    String metadataHash,String decisionHash,String planHash,TargetIdentity target,long decisionRevision,long rowCount,List<UpdateGeneration> updateGeneration) {
    public RunBinding {
        Objects.requireNonNull(runId);Objects.requireNonNull(packageId);Objects.requireNonNull(target);
        updateGeneration=List.copyOf(updateGeneration);var seen=new HashSet<TableId>();
        for(var policy:updateGeneration)if(!seen.add(policy.source()))throw new IllegalArgumentException("UPDATE audit izni aynı kaynak için yineleniyor.");
        if(formatVersion!=1||decisionRevision<1||rowCount<0||rowCount>TransferLimits.defaults().maxRows())throw new IllegalArgumentException("Günlük sürümü veya kayıt sınırı geçersiz.");
        for(String hash:List.of(packageHash,profileHash,previewHash,metadataHash,decisionHash,planHash))
            if(!hash.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Günlük plan özeti geçersiz.");
    }
    /** Audit üretimi olmayan çağıranları boş ve açık izin listesiyle korur. */
    public RunBinding(int formatVersion,UUID runId,UUID packageId,String packageHash,String profileHash,String previewHash,String metadataHash,String decisionHash,String planHash,TargetIdentity target,long decisionRevision,long rowCount) {
        this(formatVersion,runId,packageId,packageHash,profileHash,previewHash,metadataHash,decisionHash,planHash,target,decisionRevision,rowCount,List.of());
    }
    /** Doğrulanmış planın bütün kimlik bağlarını yeni çalışma kimliği altında toplar. Dosya veya SQL işlemi yapmaz. */
    public static RunBinding from(UUID runId,ExecutionPlan plan)throws IOException {
        var sources=new TreeSet<TableId>(Comparator.comparing(TableId::owner).thenComparing(TableId::name));
        plan.rows().values().stream().filter(d->d.action()==DecisionAction.UPDATE).forEach(d->sources.add(d.source().table()));
        var policies=new ArrayList<UpdateGeneration>();
        for(var source:sources) {
            var columns=OracleUpdatePolicy.columns(plan.profile(),plan.preview().target(),source);
            if(!columns.isEmpty())policies.add(new UpdateGeneration(source,plan.profile().tables().stream().filter(t->t.table().equals(source)).findFirst().orElseThrow().target(),columns));
        }
        return new RunBinding(1,runId,plan.packageId(),plan.decisions().packageHash(),plan.decisions().profileHash(),plan.decisions().previewHash(),
            plan.preview().metadataHash(),new DecisionHashes().hash(plan.decisions()),plan.hash(),plan.decisions().target(),plan.decisions().revision(),plan.rows().size(),policies);
    }
    /** Günlüğün başka hedef veya kararla kullanılması halinde işlem başlamadan hata verir. */
    public void requirePlan(ExecutionPlan plan)throws IOException {
        if(!equals(from(runId,plan)))throw new IllegalArgumentException("İşlem günlüğü bu aktarım planına ait değil.");
    }
    @Override public String toString(){return "RunBinding[runId="+runId+", rowCount="+rowCount+"]";}
}
