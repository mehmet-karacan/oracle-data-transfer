package datatransfer.oracle;

import datatransfer.model.*;
import java.util.*;

/**
 * Oracle Data Transfer profilinin INSERT sırasında hedefe bırakmasına izin verilen kolonları metadata ile doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleGeneratedColumns {
    private OracleGeneratedColumns(){}
    /** Identity, INSERT trigger ve açık DEFAULT üreteci olan kolonları döndürür. SQL çalıştırmaz. */
    public static Set<String> forInsert(TableProfile definition,TableMetadata table) {
        var keys=new HashSet<>(definition.key().columns());var triggered=new HashSet<String>();
        table.triggers().stream().filter(t->t.enabled()&&t.event().contains("INSERT")).forEach(t->triggered.addAll(t.writtenColumns()));
        var result=new LinkedHashSet<String>();
        for(var rule:definition.columns())if(rule.included()) {
            var column=table.columns().get(rule.name());if(column==null)throw new IllegalArgumentException("Üretilen kolon metadata bilgisi eksik.");
            boolean implicitKey=keys.contains(rule.name())&&definition.idStrategy().type()==IdStrategyType.IDENTITY_OR_TRIGGER&&(column.identity()||triggered.contains(rule.name()));
            boolean defaulted=column.defaultExpression()!=null&&!column.defaultExpression().isBlank()&&!column.defaultExpression().strip().equalsIgnoreCase("NULL");
            if(rule.targetGenerated()) {
                if(!column.identity()&&!triggered.contains(rule.name())&&!defaulted)throw new IllegalArgumentException("Hedefe bırakılan kolonun INSERT üreteci yok.");
                if(keys.contains(rule.name())&&!implicitKey)throw new IllegalArgumentException("Kayıt anahtarı için hedef üretimi ID stratejisiyle uyuşmuyor.");result.add(rule.name());
            } else if(implicitKey)result.add(rule.name());
            else if(column.identity()||triggered.contains(rule.name()))throw new IllegalArgumentException("Hedefin değiştirdiği ek kolon profilde açıkça tanımlanmalıdır.");
        }
        return Set.copyOf(result);
    }
}
