package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.archive.*;
import datatransfer.model.*;
import datatransfer.oracle.OracleTestFixture;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer ile 100.000 gerçek Oracle kaydını 512 MiB Java heap sınırında taşımayı sınar.
 * Paket kayıtlarını ve hedefteki her değeri bağımsız okur. Sınırı aşan seçimin paket yayımlamadığını denetler.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class VolumeRowsOperatorIT {
    private static final int ROWS=100_000;
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();

    @Test void transfers100000RowsAndRejectsOneExtraSourceRow()throws Exception {
        exercise(Stage.TRANSFER);
    }
    @Test void exportsAndVerifies100000RowsAndRejectsOneExtraSourceRow()throws Exception {
        exercise(Stage.EXPORT);
    }
    @Test void previewsAndPlans100000RowsWithoutChangingTheTarget()throws Exception {
        exercise(Stage.PLAN);
    }
    private void exercise(Stage stage)throws Exception {
        assertTrue(Runtime.getRuntime().maxMemory()<=536_870_912L,"Hacim kabulü -Pvolume-it ile 512 MiB heap sınırında çalışmalıdır.");
        try(var measured=new VolumeMeasurements("rows-100k-"+stage.name().toLowerCase(Locale.ROOT));var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            measured.report.put("rows",ROWS);long started=measured.start("fixture");
            String columns="ID NUMBER PRIMARY KEY,VALUE_NUM NUMBER NOT NULL";
            fixture.createTable("_RS",columns);fixture.createTableWithImmediateSegments("_RT",columns);
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_RS"))+" SELECT LEVEL,LEVEL*7 FROM DUAL CONNECT BY LEVEL <= "+ROWS);
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_RT"))+" VALUES(0,-1)");fixture.connection().commit();
            fixture.awaitFlashbackReady("_RS");fixture.awaitFlashbackReady("_RT");measured.end("fixture",started);
            var table=new TableProfile(fixture.table("_RS"),fixture.table("_RT"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),
                List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,true),new ColumnRule("VALUE_NUM",OracleType.NUMBER,false,true,false,false)),List.of(),new IdStrategy(IdStrategyType.PRESERVE,null));
            var profile=new Profile(1,"volume-100k",List.of(table),List.of(new RootSelection(table.table(),
                List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())),List.of(),TransferLimits.defaults());
            Path selection=directory.resolve("profile.json"),archive=directory.resolve("package.odt"),preview=directory.resolve("preview.odt"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odt");
            json.writeValue(selection.toFile(),profile);
            started=measured.start("export");var exported=operator.run(true,"export","--config",operator.config.toString(),"--profile",selection.toString(),"--output",archive.toString());measured.end("export",started);assertEquals(0,exported.code(),exported.error());
            assertEquals(ROWS,json.readTree(exported.output()).path("rowCount").asInt());measured.report.put("archiveBytes",Files.size(archive));
            started=measured.start("verify");var verified=operator.run(false,"verify","--config",operator.config.toString(),"--package",archive.toString());measured.end("verify",started);assertEquals(0,verified.code(),verified.error());
            assertEquals(ROWS,json.readTree(verified.output()).path("rowCount").asInt());
            started=measured.start("independentPackageRead");
            try(var keys=new Pkcs12KeyProvider(directory.resolve("package.p12"),operator.password.toCharArray());var source=new PackageVerifier().verify(archive,keys)) {
                var ids=new BitSet(ROWS+1);source.forEachRow(row->{
                    int id=Integer.parseInt(row.values().get("ID").value());assertTrue(id>=1&&id<=ROWS);assertFalse(ids.get(id));ids.set(id);
                    assertEquals(id*7,Integer.parseInt(row.values().get("VALUE_NUM").value()));
                });assertEquals(ROWS,ids.cardinality());
            }
            measured.end("independentPackageRead",started);
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_RS"))+" VALUES(100001,700007)");fixture.connection().commit();
            Path overflow=directory.resolve("overflow.odt");started=measured.start("overflowExport");
            var rejected=operator.run(true,"export","--config",operator.config.toString(),"--profile",selection.toString(),"--output",overflow.toString());measured.end("overflowExport",started);
            assertNotEquals(0,rejected.code());assertFalse(Files.exists(overflow));assertTarget(fixture,false);
            if(stage==Stage.EXPORT){measured.report.put("passed",true);return;}
            started=measured.start("preview");var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());measured.end("preview",started);assertEquals(0,scanned.code(),scanned.error());
            assertEquals(ROWS,json.readTree(scanned.output()).path("rowCount").asInt());
            started=measured.start("independentPreviewRead");
            try(var keys=new Pkcs12KeyProvider(directory.resolve("operator.p12"),operator.password.toCharArray());
                var document=new OperatorDocumentStore().open(preview,OperatorDocumentStore.Kind.PREVIEW,keys,profile.limits().maxUncompressedBytes());var input=document.openStream()) {
                var stored=new datatransfer.conflict.PreviewCodec().read(input,profile.limits().maxUncompressedBytes());
                assertEquals(ROWS,stored.rows().size());var ids=new BitSet(ROWS+1);
                for(var entry:stored.rows().entrySet()) {
                    int id=Integer.parseInt(entry.getKey().key().values().getFirst().value());assertTrue(id>=1&&id<=ROWS);assertFalse(ids.get(id));ids.set(id);
                    assertEquals(datatransfer.conflict.MatchResolution.Status.NONE,entry.getValue().match().status());
                    assertTrue(entry.getValue().match().candidates().isEmpty());assertTrue(entry.getValue().differences().isEmpty());
                }
                assertEquals(ROWS,ids.cardinality());
            }
            measured.end("independentPreviewRead",started);
            try(var writer=Files.newBufferedWriter(choices)) {
                writer.write(json.writeValueAsString(Map.of("formatVersion",1,"previewHash",json.readTree(scanned.output()).path("previewHash").asText(),"revision",1))+"\n");
                for(int row=1;row<=ROWS;row++)writer.write("{\"rowNumber\":"+row+",\"action\":\"INSERT_PRESERVE\",\"candidateNumber\":null,\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n");
            }
            started=measured.start("decide");var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());measured.end("decide",started);assertEquals(0,decided.code(),decided.error());
            assertEquals(ROWS,json.readTree(decided.output()).path("rowCount").asInt());assertEquals(ROWS,json.readTree(decided.output()).path("actions").path("INSERT_PRESERVE").asInt());
            if(stage==Stage.PLAN){assertTarget(fixture,false);measured.report.put("passed",true);return;}
            started=measured.start("apply");var applied=operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",json.readTree(decided.output()).path("planHash").asText());measured.end("apply",started);
            var result=json.readTree(applied.output());
            if(result!=null) {
                measured.report.put("applyOutcome",result.path("outcome").asText());measured.report.put("failureCode",result.path("failureCode").asText());
                measured.report.put("journalRecorded",result.path("journalRecorded").asBoolean());
                if(Set.of("ROLLED_BACK","NOT_STARTED").contains(result.path("outcome").asText())) {
                    assertTarget(fixture,false);measured.report.put("unchangedTargetReadbackVerified",true);
                }
            }
            assertEquals(0,applied.code(),applied.error()+applied.output());
            assertNotNull(result);assertEquals("COMMITTED",result.path("outcome").asText());assertTrue(result.path("journalRecorded").asBoolean());
            started=measured.start("independentTargetRead");assertTarget(fixture,true);measured.end("independentTargetRead",started);
            Path journal=operator.workspace.resolve("runs").resolve(result.path("runId").asText()).resolve("journal.odtj");
            started=measured.start("reconcile");var reconciled=operator.run(true,"reconcile","--config",operator.config.toString(),"--journal",journal.toString());measured.end("reconcile",started);assertEquals(0,reconciled.code(),reconciled.error());
            assertEquals("OBSERVED_AFTER",json.readTree(reconciled.output()).path("observation").asText());measured.report.put("passed",true);
        }
    }
    /**
     * Hacim kanıtının dışa aktarımda, karar planında veya gerçek uygulama sonunda bittiğini ayırır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private enum Stage {EXPORT,PLAN,TRANSFER}
    private void assertTarget(OracleTestFixture fixture,boolean transferred)throws Exception {
        try(var statement=fixture.connection().createStatement()) {
            statement.setFetchSize(1000);statement.setQueryTimeout(30);
            try(var rows=statement.executeQuery("SELECT ID,VALUE_NUM FROM "+fixture.qualified(fixture.table("_RT"))+" ORDER BY ID")) {
                int expected=0;while(rows.next()) {
                    assertEquals(expected,rows.getInt(1));assertEquals(expected==0?-1:expected*7,rows.getInt(2));expected++;
                }
                assertEquals(transferred?ROWS+1:1,expected);
            }
        }
    }
}
