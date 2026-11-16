package datatransfer.sqlclient;

import datatransfer.codec.EncodedValue;
import datatransfer.decision.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;

/**
 * Oracle Data Transfer onaylı planının hedef kimliğini, şemasını, envanterini ve sequence ayarlarını SQL kontrollerine bağlar.
 * Yakalama öncesi ve sonrası canlı metadata doğrulanır. Yeni şemayı kendiliğinden onaylamaz.
 * Metadata blokları güncel sözlüğü bağımsız transaction içinde okur ve yalnız bu transaction'ı rollback eder.
 * İş transaction'ına commit veya rollback göndermez. DDL ve iş DML'i çalıştırmaz.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
public final class SqlSchemaGuard {
    private final String planHash;private final TargetIdentity identity;
    private final List<SqlTableInventory> inventories;private final List<SqlObjectGuard> objects;
    private final List<SqlSequenceGuard> sequences;private final List<String> privileges;
    private SqlSchemaGuard(ExecutionPlan plan,List<SqlTableInventory> inventories,List<SqlObjectGuard> objects,List<SqlSequenceGuard> sequences,List<String> privileges) {
        planHash=plan.hash();identity=plan.preview().target().identity();this.inventories=List.copyOf(inventories);this.objects=List.copyOf(objects);
        this.sequences=List.copyOf(sequences);this.privileges=List.copyOf(privileges);
    }
    /** Planla aynı canlı metadata ve referans görünürlüğünden sınırlı nesne kontrol görüntüleri alır. */
    public static SqlSchemaGuard capture(OracleSession target,ExecutionPlan plan)throws IOException,SQLException {
        Objects.requireNonNull(target);Objects.requireNonNull(plan);requireCurrent(target,plan);
        var inventories=new ArrayList<SqlTableInventory>();var objects=new ArrayList<SqlObjectGuard>();var sequences=new ArrayList<SqlSequenceGuard>();var privileges=new ArrayList<String>();
        var seen=new HashSet<String>();
        for(var table:plan.preview().target().tables().values().stream().sorted(Comparator.comparing((TableMetadata t)->t.table().owner()).thenComparing(t->t.table().name())).toList()) {
            inventories.add(SqlTableInventory.capture(target.connection(),table.table(),plan.preview().references().complete()));
            objects.add(SqlObjectGuard.capture(target.connection(),"TABLE",table.table()));
            for(var index:table.indexes())if(seen.add("INDEX\0"+index.owner()+"\0"+index.name()))objects.add(SqlObjectGuard.capture(target.connection(),"INDEX",new TableId(index.owner(),index.name())));
            for(var trigger:table.triggers())if(seen.add("TRIGGER\0"+trigger.owner()+"\0"+trigger.name()))objects.add(SqlObjectGuard.capture(target.connection(),"TRIGGER",new TableId(trigger.owner(),trigger.name())));
            if(!table.table().owner().equals(plan.preview().target().identity().sessionUser()))privileges.add(privileges(table));
        }
        for(var sequence:plan.preview().target().sequences().values().stream().sorted(Comparator.comparing((SequenceMetadata s)->s.sequence().owner()).thenComparing(s->s.sequence().name())).toList())sequences.add(new SqlSequenceGuard(sequence));
        requireCurrent(target,plan);return new SqlSchemaGuard(plan,inventories,objects,sequences,privileges);
    }
    /** Kontrollerin bağlı olduğu onaylı plan özetini verir. */
    public String planHash(){return planHash;}
    /** Kimlikten başlayarak sınırlı SQL bloklarını yazar. Hata veya başarısız yakalama kısmi çıktıya yetki vermez. */
    public void writeTo(Writer output)throws IOException {
        Objects.requireNonNull(output);block(output,SqlTargetIdentity.render(identity,"ODT_SCHEMA_"+UUID.randomUUID().toString().replace("-","")));
        for(var inventory:inventories)block(output,inventory.render());
        for(String privilege:privileges)block(output,privilege);
        for(var object:objects)block(output,object.render());
        for(var sequence:sequences)block(output,sequence.render());
    }
    private static void requireCurrent(OracleSession target,ExecutionPlan plan)throws IOException,SQLException {
        var metadata=new OracleMetadataReader().inspect(target,plan.profile(),MetadataSide.TARGET);
        var report=new SqlClientCapabilities().check(plan,metadata);if(!report.supported())throw new PlanValidationException(report.issues());
        if(!new OracleReferenceReader().inspect(target,metadata.tables().keySet()).equals(plan.preview().references()))throw new IllegalArgumentException("SQL şema kontrolü için gelen referanslar değişti.");
    }
    private static void block(Writer output,String sql)throws IOException {
        if(!sql.endsWith("/\n"))throw new IOException("SQL şema kontrol bloğu eksik.");
        String current="DECLARE\nPRAGMA AUTONOMOUS_TRANSACTION;\nBEGIN\n"+sql.substring(0,sql.length()-2)
            +"ROLLBACK;\nEXCEPTION WHEN OTHERS THEN\nROLLBACK;\nRAISE;\nEND;\n/\n";
        if(current.getBytes(StandardCharsets.UTF_8).length>1_048_576||current.lines().anyMatch(line->line.getBytes(StandardCharsets.UTF_8).length>2000))throw new IOException("SQL şema kontrol bloğu boyut sınırını aşıyor.");
        output.write(current);
    }
    /** Başka owner tablosunda okuyucunun kullandığı rol, PUBLIC ve ANY yetki birleşimini aynı oturumda yeniden sınar. */
    static String privileges(TableMetadata table) {
        String query="SELECT DISTINCT P FROM (\nSELECT PRIVILEGE P FROM ALL_TAB_PRIVS WHERE TABLE_SCHEMA COLLATE BINARY="+literal(table.table().owner())
            +"\nAND TABLE_NAME COLLATE BINARY="+literal(table.table().name())
            +"\nAND (GRANTEE COLLATE BINARY=SYS_CONTEXT('USERENV','SESSION_USER') OR GRANTEE='PUBLIC' OR GRANTEE COLLATE BINARY IN (SELECT ROLE FROM SESSION_ROLES))"
            +"\nUNION ALL SELECT SUBSTR(PRIVILEGE,1,INSTR(PRIVILEGE,' ')-1) P FROM SESSION_PRIVS\nWHERE PRIVILEGE IN ('SELECT ANY TABLE','READ ANY TABLE','INSERT ANY TABLE','UPDATE ANY TABLE','DELETE ANY TABLE'))";
        var expected=table.privileges().stream().sorted().map(SqlSchemaGuard::literal).toList();
        String sql="DECLARE n PLS_INTEGER; m PLS_INTEGER;\nBEGIN\nSELECT COUNT(*) INTO n FROM (\n"+query+"\n);\n";
        sql+="SELECT COUNT(*) INTO m FROM (\n"+query+"\n) WHERE "+(expected.isEmpty()?"1=0":"P COLLATE BINARY IN (\n"+String.join(",\n",expected)+"\n)")+";\n";
        return sql+"IF n<>"+expected.size()+" OR m<>"+expected.size()+" THEN RAISE_APPLICATION_ERROR(-20989,'ODT_PRIVILEGES_CHANGED'); END IF;\nEND;\n/\n";
    }
    private static String literal(String value) {
        var column=new ColumnMetadata("METADATA_TEXT","VARCHAR2",null,512,null,null,128,"C",false,1,false,false,false,null,null,false,null,"BINARY");
        return new OracleSqlLiteral().render(new EncodedValue(OracleType.VARCHAR2,value,null),column);
    }
}
