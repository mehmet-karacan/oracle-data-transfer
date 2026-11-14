package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.conflict.*;
import java.util.*;
import java.io.IOException;

/**
 * Oracle Data Transfer karar sürümünü belirli paket, profil, hedef ve önizleme içeriğine bağlar.
 * Eksik kararlar düzenleme sırasında tutulabilir. Yürütülebilir plan bütün kayıtların kararını ayrıca doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record DecisionSet(int formatVersion,long revision,String packageHash,String profileHash,String previewHash,TargetIdentity target,List<RowDecision> rows) {
    public DecisionSet {
        if(formatVersion!=1||revision<1||!validHash(packageHash)||!validHash(profileHash)||!validHash(previewHash)||target==null||rows==null
            ||rows.size()>TransferLimits.defaults().maxRows())throw new IllegalArgumentException("Karar sürümü veya önizleme bağı geçersiz.");
        rows=List.copyOf(rows);var ids=new HashSet<SourceRowId>();
        for(var row:rows)if(!ids.add(row.source()))throw new IllegalArgumentException("Kaynak kaydın kararı yineleniyor.");
    }
    /** Operatör seçimlerini tam olarak incelenen önizlemeye bağlar. SQL veya dosya yazmaz. */
    public static DecisionSet bind(Preview preview,long revision,List<RowDecision> decisions)throws IOException {
        return new DecisionSet(1,revision,preview.packageHash(),preview.profileHash(),new PreviewHashes().preview(preview),preview.target().identity(),decisions);
    }
    private static boolean validHash(String value){return value!=null&&value.matches("[0-9a-f]{64}");}
    @Override public String toString(){return "DecisionSet[formatVersion="+formatVersion+", revision="+revision+", rowCount="+rows.size()+"]";}
}
