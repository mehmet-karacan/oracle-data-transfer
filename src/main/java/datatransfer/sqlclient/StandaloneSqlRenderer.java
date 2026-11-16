package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.decision.*;
import datatransfer.model.*;
import datatransfer.oracle.OracleUpdatePolicy;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Oracle Data Transfer sabit SQL planını hedef, şema, ön görüntü ve son görüntü kontrolleriyle akışa yazar.
 * Açık iş değerleri içerir. Çağıran özel dosyaya yazmalı ve yalnız tam üretimden sonra yayımlamalıdır.
 * Yeni ID ayırmaz veya günlük yazmaz. Betik commit yapmaz ve başarılı EXIT komutu üretmez.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
public final class StandaloneSqlRenderer {
    private final OracleTextRules text;
    /** Hedef bağlantısının doğrulanmış karakter kurallarını alır. */
    public StandaloneSqlRenderer(OracleTextRules text){this.text=Objects.requireNonNull(text);}
    /** Aynı plana bağlı şema ve sabit eşlemelerle tam betiği üretir. Kısmi çıktı çalıştırılmamalıdır. */
    public void writeTo(ScriptArtifact artifact,SqlSchemaGuard schema,Writer output)throws IOException {
        Objects.requireNonNull(artifact);Objects.requireNonNull(schema);Objects.requireNonNull(output);
        if(!artifact.planHash().equals(schema.planHash()))throw new IllegalArgumentException("SQL şema kontrolü farklı plana bağlı.");
        artifact.verifyUnchanged();var plan=artifact.plan();var definitions=new HashMap<TableId,TableProfile>();plan.profile().tables().forEach(table->definitions.put(table.table(),table));
        output.write("-- Oracle Data Transfer acik SQL aktarimi\n-- Author: Mehmet KARACAN\n-- Date: "+java.time.LocalDate.now()+"\n-- Yalniz yeni ve baska is yapilmamis oturumda calistirin.\n");
        output.write("SET ECHO OFF\nSET DEFINE OFF\nSET VERIFY OFF\nSET FEEDBACK ON\nSET HEADING OFF\nSET PAGESIZE 0\nSET LINESIZE 32767\nSET SERVEROUTPUT OFF\nSET AUTOPRINT OFF\nSET SQLBLANKLINES ON\nSET AUTOCOMMIT OFF\nSET EXITCOMMIT OFF\nWHENEVER SQLERROR EXIT FAILURE ROLLBACK\nWHENEVER OSERROR EXIT FAILURE ROLLBACK\nALTER SESSION SET NLS_NCHAR_CONV_EXCP=TRUE;\nALTER SESSION SET NLS_CALENDAR='GREGORIAN';\nSET TRANSACTION ISOLATION LEVEL SERIALIZABLE;\n");
        schema.writeTo(output);
        for(var id:artifact.preflightOrder()) {
            var definition=definitions.get(id.table());var metadata=plan.preview().target().tables().get(definition.target());
            var decision=plan.rows().get(id);var expected=plan.matches().get(id).candidates().getFirst().preimage();
            block(output,new SqlImageGuard(metadata,text).render(decision.target(),expected,true));
        }
        for(var id:artifact.operations())block(output,artifact.checkKeys(artifact.expected(id)));
        String binding="ODT_POST_"+UUID.randomUUID().toString().replace("-","").substring(0,16);
        var control=new SqlPostimageGuard(plan.preview().target().tables().values().iterator().next(),text);block(output,control.initialize(binding));
        int ordinal=0;
        for(var id:artifact.operations()) {
            var row=artifact.expected(id);var metadata=plan.preview().target().tables().get(row.table());var definition=definitions.get(id.table());
            var expected=new LinkedHashMap<>(row.values());var generated=new HashSet<>(row.pendingColumns());
            if(row.action()==DecisionAction.UPDATE)generated.addAll(OracleUpdatePolicy.columns(plan.profile(),plan.preview().target(),id.table()));
            generated.forEach(expected::remove);var target=new TargetRowId(row.table(),row.key());
            block(output,artifact.checkKeys(row));block(output,artifact.mutation(id));
            block(output,new SqlImageGuard(metadata,text).render(target,expected,false));
            block(output,new SqlPostimageGuard(metadata,text).capture(target,columns(definition),binding,ordinal++));
        }
        block(output,control.requireCount(binding,ordinal));ordinal=0;
        output.write("SET CONSTRAINTS ALL IMMEDIATE;\n");
        for(var id:artifact.operations()) {
            var row=artifact.expected(id);var metadata=plan.preview().target().tables().get(row.table());
            block(output,new SqlPostimageGuard(metadata,text).verify(new TargetRowId(row.table(),row.key()),columns(definitions.get(id.table())),binding,ordinal++));
        }
        schema.writeTo(output);block(output,control.release(binding));artifact.verifyUnchanged();
        output.write("PROMPT ODT_MANUAL_READY_"+plan.hash()+"\nPROMPT Islem henuz commit edilmedi. Sonucu kontrol edip COMMIT veya ROLLBACK secin.\n");
    }
    private static List<String> columns(TableProfile definition){return definition.columns().stream().filter(ColumnRule::included).map(ColumnRule::name).sorted().toList();}
    private static void block(Writer output,String sql)throws IOException {
        if(sql.getBytes(StandardCharsets.UTF_8).length>1_048_576||sql.lines().anyMatch(line->line.getBytes(StandardCharsets.UTF_8).length>2000))throw new IOException("Bağımsız SQL bloğu boyut sınırını aşıyor.");output.write(sql);
    }
}
