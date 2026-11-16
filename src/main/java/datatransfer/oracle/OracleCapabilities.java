package datatransfer.oracle;

import java.util.*;
import datatransfer.model.*;
import datatransfer.profile.ProfileValidator;
import datatransfer.profile.ValidationIssue;

/**
 * Oracle Data Transfer profilini gerçek metadata ile karşılaştırır ve desteklenmeyen yüklemeyi engeller.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleCapabilities {
    /** İncelenmemiş hedef trigger'larını işlem engeli sayarak profili denetler. */
    public CapabilityReport check(MetadataSnapshot snapshot, Profile profile) { return check(snapshot,profile,Set.of()); }

    /** Yalnız tam tanım ve gövde özeti operatörce onaylanan trigger'ların inceleme engelini kaldırır. */
    public CapabilityReport check(MetadataSnapshot snapshot, Profile profile, Set<String> approvedTriggerHashes) {
        var issues=new ArrayList<>(new ProfileValidator().validate(profile).issues());
        if(!issues.isEmpty())return new CapabilityReport(issues);
        if(snapshot==null){add(issues,"METADATA_REQUIRED","$","Canlı metadata gereklidir.");return new CapabilityReport(issues);}
        issues.addAll(snapshot.issues());
        if(snapshot.identity()==null || snapshot.identity().databaseMajorVersion()!=19) add(issues,"UNVERIFIED_DATABASE_VERSION","$","Oracle sürümü bu sürümün doğrulama matrisi dışında.");
        var mappings=new HashMap<TableId,TableId>();
        for(int i=0;i<profile.tables().size();i++){
            var definition=profile.tables().get(i); String path="$.tables["+i+"]";
            var tableId=snapshot.side()==MetadataSide.SOURCE?definition.table():definition.target();
            mappings.put(definition.table(),tableId);
            var table=snapshot.tables().get(tableId);
            if(table==null){add(issues,"TABLE_METADATA_MISSING",path,"Profil tablosunun metadata bilgisi eksik.");continue;}
            if(!table.selectable())add(issues,"SELECT_REQUIRED",path,"Tabloda SELECT erişimi yok veya kanıtlanamıyor.");
            if(table.temporary())add(issues,"TEMPORARY_TABLE_UNSUPPORTED",path,"Geçici tablo aktarımı desteklenmiyor.");
            if(!table.policiesVisible())add(issues,"POLICY_VISIBILITY_UNKNOWN",path,"Satır erişim politikalarının görünürlüğü doğrulanamıyor.");
            if(!table.enabledPolicies().isEmpty())add(issues,"ROW_POLICY_REVIEW_REQUIRED",path,"Etkin satır erişim politikası ayrıca incelenmelidir.");
            var protectedColumns=new HashSet<String>();
            for(var constraint:table.constraints()){
                if(Set.of("P","U","R").contains(constraint.type()))protectedColumns.addAll(constraint.columns());
            }
            for(var index:table.indexes())if(index.unique())protectedColumns.addAll(index.columns());
            var declaredColumns=new HashSet<String>();
            definition.columns().forEach(c->declaredColumns.add(c.name()));
            for(String name:protectedColumns)if(table.columns().containsKey(name)&&!declaredColumns.contains(name))
                add(issues,"PROTECTED_COLUMN_MISSING",path+".columns","Gerçek anahtar veya ilişki kolonu profilde eksik.");
            for(var column:definition.columns()){
                var actual=table.columns().get(column.name());
                if(actual==null){add(issues,"COLUMN_NOT_VISIBLE",path+".columns","Kolon gerçek tabloda görünmüyor.");continue;}
                var actualType=supportedType(actual);
                if(column.included() && actualType.isEmpty())add(issues,"UNSUPPORTED_TYPE",path+".columns","Seçilen kolon tipi kayıpsız aktarım kapsamı dışında.");
                else if(actualType.isPresent() && actualType.get()!=column.type())add(issues,"TYPE_MISMATCH",path+".columns","Profil tipi gerçek kolon tipiyle uyuşmuyor.");
                if(column.nullable()!=actual.nullable())add(issues,"NULLABILITY_MISMATCH",path+".columns","Profilin NULL beyanı gerçek kolonla uyuşmuyor.");
                if(protectedColumns.contains(column.name()) && (column.masked()||!column.included()))add(issues,"PROTECTED_COLUMN",path+".columns","Gerçek anahtar veya ilişki kolonu korunmalıdır.");
                if(column.unique()&&!isKey(table,List.of(column.name()),null))add(issues,"UNIQUE_MISMATCH",path+".columns","Benzersizlik beyanını etkin bir anahtar doğrulamıyor.");
                if(snapshot.side()==MetadataSide.TARGET&&actual.virtualColumn()&&column.included())add(issues,"VIRTUAL_COLUMN_WRITE",path+".columns","Sanal kolona doğrudan yazılamaz.");
            }
            if(definition.key()!=null && !isKey(table,definition.key().columns(),definition.key().kind()==KeyKind.PRIMARY_KEY?"P":"U"))add(issues,"KEY_MISMATCH",path+".key","Profil anahtarı etkin ve doğrulanmış gerçek anahtarla aynı sırada değil.");
            if(definition.key()!=null)checkNotNull(table,definition.key().columns(),path+".key",issues);
            if(!definition.matchColumns().isEmpty()){
                if(!isKey(table,definition.matchColumns(),null))add(issues,"MATCH_KEY_NOT_UNIQUE",path+".matchColumns","İş anahtarı etkin bir PK veya unique constraint değil.");
                checkNotNull(table,definition.matchColumns(),path+".matchColumns",issues);
            }
            if(snapshot.side()==MetadataSide.TARGET)checkTarget(table,definition,snapshot,path,approvedTriggerHashes,issues);
        }
        for(int i=0;i<profile.relations().size();i++){
            var relation=profile.relations().get(i);
            boolean toParent=relation.direction()==RelationDirection.CHILD_TO_PARENT;
            var childId=mappings.get(toParent?relation.from():relation.to());
            var parentId=mappings.get(toParent?relation.to():relation.from());
            var child=snapshot.tables().get(childId);
            var childColumns=toParent?relation.fromColumns():relation.toColumns();
            var parentColumns=toParent?relation.toColumns():relation.fromColumns();
            if(relation.kind()==RelationKind.LOGICAL){
                var parent=snapshot.tables().get(parentId);
                if(parent==null||!isKey(parent,parentColumns,null))
                    add(issues,"LOGICAL_PARENT_KEY_REQUIRED","$.relations["+i+"]","Açık iş ilişkisi etkin ve doğrulanmış bir parent anahtarına bağlanmalıdır.");
                if(parent!=null)checkNotNull(parent,parentColumns,"$.relations["+i+"]",issues);
                continue;
            }
            boolean found=child!=null&&child.constraints().stream().anyMatch(c->c.type().equals("R")&&c.enabled()&&c.validated()
                &&c.columns().equals(childColumns)&&Objects.equals(c.referencedTable(),parentId)&&c.referencedColumns().equals(parentColumns));
            if(!found)add(issues,"RELATION_MISMATCH","$.relations["+i+"]","İlişki gerçek, etkin ve doğrulanmış FK ile uyuşmuyor.");
        }
        return new CapabilityReport(issues);
    }

    private void checkTarget(TableMetadata table,TableProfile definition,MetadataSnapshot snapshot,String path,Set<String> approved,List<ValidationIssue> issues){
        for(var index:table.indexes()){
            if(index.unique()&&index.expressionBased())add(issues,"FUNCTION_INDEX_UNSUPPORTED",path,"Fonksiyon tabanlı unique indeks için güvenilir çakışma değerlendirmesi yok.");
            if("UNUSABLE".equals(index.status()))add(issues,"UNUSABLE_INDEX",path,"Kullanılamayan indeks hedef yazımını engelleyebilir.");
        }
        for(var trigger:table.triggers())if(trigger.enabled()&&(!trigger.bodyVisible()||!approved.contains(trigger.bodyHash())))add(issues,"TRIGGER_REVIEW_REQUIRED",path,"Etkin trigger'ın yan etkileri ve çağırdığı kod incelenmelidir.");
        var included=new HashSet<String>();definition.columns().stream().filter(ColumnRule::included).map(ColumnRule::name).forEach(included::add);
        for(var column:table.columns().values()){
            boolean hasDefault=column.defaultExpression()!=null&&!column.defaultExpression().isBlank()&&!column.defaultExpression().strip().equalsIgnoreCase("NULL");
            if(!included.contains(column.name())&&!column.nullable()&&!column.virtualColumn()&&!column.identity()&&!hasDefault)add(issues,"REQUIRED_TARGET_COLUMN",path,"Dışlanan hedef kolon zorunlu ve varsayılansız.");
        }
        if(definition.key()==null||definition.idStrategy()==null)return;
        try{OracleGeneratedColumns.forInsert(definition,table);}catch(IllegalArgumentException error){add(issues,"GENERATED_COLUMN_POLICY",path,"Hedefte üretilen kolonlar profil veya ID stratejisiyle uyuşmuyor.");}
        boolean generated=definition.key().columns().stream().anyMatch(name->table.columns().containsKey(name)&&table.columns().get(name).identity());
        boolean triggerWritesKey=table.triggers().stream().filter(TriggerMetadata::enabled).anyMatch(t->definition.key().columns().stream().anyMatch(t.writtenColumns()::contains));
        var strategy=definition.idStrategy();
        if(strategy.type()==IdStrategyType.PRESERVE&&(generated||triggerWritesKey))add(issues,"PRESERVE_GENERATED_KEY",path,"Üretilen veya trigger ile değişen anahtar için koruma stratejisi kanıtlanamıyor.");
        if(strategy.type()==IdStrategyType.IDENTITY_OR_TRIGGER&&!generated&&!triggerWritesKey)add(issues,"MISSING_KEY_GENERATOR",path,"Anahtarı üreten identity veya trigger bulunamadı.");
        if(strategy.type()==IdStrategyType.SEQUENCE){
            if(generated||triggerWritesKey)add(issues,"CONFLICTING_KEY_GENERATOR",path,"Sequence stratejisi mevcut anahtar üretimiyle çakışıyor.");
            if(definition.key().columns().size()!=1 || supportedType(table.columns().get(definition.key().columns().getFirst())).orElse(null)!=OracleType.NUMBER)add(issues,"INVALID_SEQUENCE_KEY",path,"Sequence tek NUMBER anahtarı gerektirir.");
            var sequence=snapshot.sequences().get(strategy.sequence());
            if(sequence==null)add(issues,"SEQUENCE_NOT_VISIBLE",path,"Sequence erişimi doğrulanamadı.");
            else if(sequence.cycle())add(issues,"CYCLING_SEQUENCE",path,"Döngülü sequence çakışmasız anahtar üretimini garanti etmez.");
            else if(sequence.scalable()||sequence.sharded()||sequence.sessionScoped())add(issues,"UNVERIFIED_SEQUENCE_MODE",path,"Scalable, sharded veya oturuma özel sequence bu aktarım sürümünde doğrulanmadı.");
        }
    }

    /** Oracle sözlük tipi adını desteklenen taşıma tipine dönüştürür. */
    public Optional<OracleType> supportedType(ColumnMetadata column){
        if(column==null||column.typeOwner()!=null)return Optional.empty();
        String name=column.dataType().replaceAll("\\([0-9]+\\)","").trim().replace(' ','_');
        try{return Optional.of(OracleType.valueOf(name));}catch(IllegalArgumentException error){return Optional.empty();}
    }
    private boolean isKey(TableMetadata table,List<String> columns,String type){return table.constraints().stream().anyMatch(c->c.enabled()&&c.validated()&&(type==null?Set.of("P","U").contains(c.type()):type.equals(c.type()))&&c.columns().equals(columns));}
    private void checkNotNull(TableMetadata table,List<String> columns,String path,List<ValidationIssue> issues){for(String name:columns){var column=table.columns().get(name);if(column!=null&&column.nullable())add(issues,"NULLABLE_ACTUAL_KEY",path,"Gerçek kimlik veya iş anahtarı NULL kabul ediyor.");}}
    private void add(List<ValidationIssue> issues,String code,String path,String message){issues.add(new ValidationIssue(code,path,message));}
}
