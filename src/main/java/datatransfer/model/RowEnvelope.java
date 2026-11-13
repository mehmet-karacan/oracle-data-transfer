package datatransfer.model;

import datatransfer.codec.EncodedValue;
import java.util.Map;

/**
 * Oracle Data Transfer kaydının sürümlü tipli payload değerlerini kaynak anahtarına bağlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record RowEnvelope(int formatVersion,SourceRowId id,Map<String,EncodedValue> values) {
    public RowEnvelope {
        if(formatVersion!=1||id==null||id.source()==null||id.table()==null||id.key()==null||values==null||values.isEmpty()||values.size()>1024
            ||id.source().databaseName()==null||id.source().databaseName().isBlank()||id.source().databaseUniqueName()==null||id.source().databaseUniqueName().isBlank()
            ||!OracleIdentifier.valid(id.table().owner())||!OracleIdentifier.valid(id.table().name()))throw new IllegalArgumentException("Tipli kayıt kimliği veya sürümü geçersiz.");
        values=Map.copyOf(values);
        if(values.keySet().stream().anyMatch(name->!OracleIdentifier.valid(name)))throw new IllegalArgumentException("Payload kolon adı geçersiz.");
        for(int i=0;i<id.key().columns().size();i++) {
            var encoded=values.get(id.key().columns().get(i));
            if(encoded==null||encoded.lob()!=null||!new OracleValue(encoded.type(),encoded.value()).equals(id.key().values().get(i)))
                throw new IllegalArgumentException("Payload anahtarı kaynak kayıt kimliğiyle uyuşmuyor.");
        }
    }
}
