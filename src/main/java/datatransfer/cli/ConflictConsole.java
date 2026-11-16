package datatransfer.cli;

import datatransfer.conflict.*;
import java.io.IOException;
import java.util.*;

/**
 * Oracle Data Transfer önizlemesini kayıt ve aday numarasıyla operatöre sunar.
 * Anahtar veya kolon değerlerini rapora eklemez. Karar numaraları özgün önizleme sırasına bağlıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ConflictConsole {
    /** Özgün SCN ve hash ile maskeli çakışma listesini verir. Veritabanına bağlanmaz veya karar seçmez. */
    public Map<String,Object> report(Preview preview)throws IOException {
        var rows=new ArrayList<Map<String,Object>>();int number=0;
        for(var entry:preview.rows().entrySet()) {
            var value=entry.getValue();var candidates=new ArrayList<Map<String,Object>>();int candidateNumber=0;
            for(var candidate:candidates(value)) {
                var columns=new TreeSet<String>();value.differences().stream().filter(diff->diff.target().equals(candidate.target())).forEach(diff->columns.add(diff.column()));
                candidates.add(Map.of("candidateNumber",++candidateNumber,"table",candidate.target().table(),"keyColumns",candidate.target().key().columns(),"changedColumns",columns));
            }
            rows.add(Map.of("rowNumber",++number,"table",entry.getKey().table(),"status",value.match().status(),"reason",value.match().reason(),"candidates",candidates));
        }
        return Map.of("previewHash",new PreviewHashes().preview(preview),"targetScn",preview.targetScn(),"target",preview.target().identity(),"rowCount",rows.size(),"rows",rows);
    }
    /** Aynı hedefe farklı anahtar kurallarıyla bulunan adayları ilk görünme sırasıyla tekilleştirir. */
    public List<MatchCandidate> candidates(RowPreview row) {
        var values=new LinkedHashMap<TargetRowId,MatchCandidate>();row.match().candidates().forEach(candidate->values.putIfAbsent(candidate.target(),candidate));return List.copyOf(values.values());
    }
}
