package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.archive.*;
import datatransfer.conflict.PreviewCodec;
import datatransfer.model.*;
import datatransfer.oracle.OracleTestFixture;
import datatransfer.recovery.*;
import datatransfer.sqlclient.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer render-sql komutunu gerçek Oracle, şifreli günlük ve iki native istemciyle sınar.
 * Sabit yeni ID, ilişkili çocuklar, özel açık dosya ve elle commit sonrası belirsiz günlük sınırını doğrular.
 * Yalnız rastgele fixture tablolarını kullanır. CREATE yetkisiz veya TCPS kabulü değildir.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class SqlClientRenderOperatorIT {
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();
    @Test void rendersSqlPlusFileWithDurableMappingsAndAnExplicitCommit()throws Exception {exercise(ClientExecutable.Kind.SQLPLUS);}
    @Test void rendersSqlclFileWithDurableMappingsAndAnExplicitCommit()throws Exception {exercise(ClientExecutable.Kind.SQLCL);}
    private void exercise(ClientExecutable.Kind kind)throws Exception {
        try(var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(Files.createDirectory(directory.resolve("manual path ğ")))) {
            String parent="ID NUMBER PRIMARY KEY,CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(100 CHAR)";
            fixture.createTable("_SP",parent);fixture.createTableWithImmediateSegments("_TP",parent);fixture.createSequence("_SQ");
            for(String side:List.of("S","T"))fixture.createTableWithImmediateSegments("_"+side+"C","P_ID NUMBER NOT NULL,LINE_NO NUMBER NOT NULL,PRIMARY KEY(P_ID,LINE_NO),FOREIGN KEY(P_ID) REFERENCES "+q(fixture,"_"+side+"P")+"(ID)");
            for(int id=1;id<=3;id++){fixture.execute("INSERT INTO "+q(fixture,"_SP")+" VALUES("+id+",'code"+id+"','incoming-ğ😀-"+id+"')");fixture.execute("INSERT INTO "+q(fixture,"_SC")+" VALUES("+id+",1)");}
            fixture.execute("INSERT INTO "+q(fixture,"_TP")+" VALUES(90,'code2','before-update')");fixture.execute("INSERT INTO "+q(fixture,"_TP")+" VALUES(91,'code3','keep-reuse')");fixture.execute("INSERT INTO "+q(fixture,"_TC")+" VALUES(91,77)");fixture.connection().commit();
            for(String suffix:List.of("_SP","_SC","_TP","_TC"))fixture.awaitFlashbackReady(suffix);
            var tables=List.of(new TableProfile(fixture.table("_SP"),fixture.table("_TP"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(number("ID"),new ColumnRule("CODE",OracleType.VARCHAR2,false,true,false,true),new ColumnRule("NOTE",OracleType.VARCHAR2,true,true,false,false)),List.of("CODE"),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_SQ"))),
                new TableProfile(fixture.table("_SC"),fixture.table("_TC"),new StableKey(KeyKind.PRIMARY_KEY,List.of("P_ID","LINE_NO")),List.of(number("P_ID"),number("LINE_NO")),List.of(),new IdStrategy(IdStrategyType.COMPOSITE,null)));
            var relation=new Relation("children",fixture.table("_SP"),List.of("ID"),fixture.table("_SC"),List.of("P_ID"),RelationDirection.PARENT_TO_CHILD);
            var profile=new Profile(1,"sql-file-operator",tables,List.of(new RootSelection(fixture.table("_SP"),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of(List.of("children")))),List.of(relation),TransferLimits.defaults());
            Path selection=directory.resolve("profile.json"),archive=directory.resolve("source.odtp"),preview=directory.resolve("preview.odto"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odto");json.writeValue(selection.toFile(),profile);
            assertEquals(0,operator.run(true,"export","--config",operator.config.toString(),"--profile",selection.toString(),"--output",archive.toString()).code());
            var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,scanned.code(),scanned.error());
            var lines=new StringBuilder(json.writeValueAsString(Map.of("formatVersion",1,"revision",1,"previewHash",json.readTree(scanned.output()).get("previewHash").asText()))).append('\n');
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray());var document=new OperatorDocumentStore().open(preview,OperatorDocumentStore.Kind.PREVIEW,keys,1_048_576);var input=document.openStream()) {
                int index=0;for(var row:new PreviewCodec().read(input,1_048_576).rows().entrySet()) {
                    String action="INSERT_NEW";Integer candidate=null;var updates=List.<String>of();
                    if(row.getKey().table().equals(fixture.table("_SP"))) {
                        String id=row.getKey().key().values().getFirst().value();if(id.equals("2")){action="UPDATE";candidate=1;updates=List.of("NOTE");}else if(id.equals("3")){action="SKIP_REUSE";candidate=1;}
                    }
                    var choice=new LinkedHashMap<String,Object>();choice.put("rowNumber",++index);choice.put("action",action);choice.put("candidateNumber",candidate);choice.put("updateColumns",updates);choice.put("nullOverwriteColumns",List.of());lines.append(json.writeValueAsString(choice)).append('\n');
                }
            }
            Files.writeString(choices,lines);var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());assertEquals(0,decided.code(),decided.error());String hash=json.readTree(decided.output()).get("planHash").asText();
            assertEquals(2,render(operator,false,archive,plan,"0".repeat(64),"true").code());assertFalse(Files.exists(operator.workspace));
            assertEquals(2,render(operator,false,archive,plan,hash,"false").code());assertFalse(Files.exists(operator.workspace));
            var rendered=render(operator,true,archive,plan,hash,"true");assertEquals(0,rendered.code(),rendered.error());var result=json.readTree(rendered.output());assertEquals("MANUAL_PENDING",result.get("outcome").asText());assertFalse(result.get("commitConfirmed").asBoolean());
            Path script=Path.of(result.get("sqlFile").asText()),journal=Path.of(result.get("journal").asText());assertTrue(Files.isRegularFile(script));assertEquals("transfer.sql",script.getFileName().toString());assertFalse(rendered.output().contains("incoming-"));assertBefore(fixture);
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray())) {
                var recovered=new RunRecovery().load(journal,keys);assertEquals(RunState.APPLYING,recovered.state());assertEquals(6,recovered.allocations().size());assertEquals(6,recovered.fixedMappings().size());assertTrue(recovered.mappings().isEmpty());assertTrue(recovered.afterImages().isEmpty());
            }
            assertEquals(3,render(operator,false,archive,plan,hash,"true").code());assertEquals(3,operator.run(false,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash).code());
            NativeSqlFileSession.runFileCommand(kind,script,directory,false);assertBefore(fixture);
            NativeSqlFileSession.runFileCommand(kind,script,directory,true);
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT p.ID,p.NOTE,c.LINE_NO FROM "+q(fixture,"_TP")+" p JOIN "+q(fixture,"_TC")+" c ON c.P_ID=p.ID WHERE c.LINE_NO=1 ORDER BY p.CODE")) {
                for(int i=0;i<3;i++){assertTrue(rows.next());assertEquals(new int[]{100,90,91}[i],rows.getInt(1));assertEquals(List.of("incoming-ğ😀-1","incoming-ğ😀-2","keep-reuse").get(i),rows.getString(2));assertEquals(1,rows.getInt(3));}assertFalse(rows.next());
            }
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT COUNT(*) FROM "+q(fixture,"_TC")+" WHERE P_ID=91 AND LINE_NO=77")){assertTrue(rows.next());assertEquals(1,rows.getInt(1));}
            try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT "+q(fixture,"_SQ")+".NEXTVAL FROM DUAL")){assertTrue(rows.next());assertEquals(101,rows.getInt(1));}
            var reported=operator.run(false,"report","--config",operator.config.toString(),"--journal",journal.toString());assertEquals(4,reported.code());assertEquals("APPLYING",json.readTree(reported.output()).get("state").asText());
            var reconciled=operator.run(true,"reconcile","--config",operator.config.toString(),"--journal",journal.toString());assertEquals(4,reconciled.code());assertEquals("AMBIGUOUS",json.readTree(reconciled.output()).get("observation").asText());assertFalse(json.readTree(reconciled.output()).get("commitProvenByObservation").asBoolean());
            assertEquals(2,operator.run(false,"cleanup","--config",operator.config.toString(),"--runs",result.get("runId").asText()).code());assertTrue(Files.exists(script));assertTrue(Files.exists(journal));
        }
    }
    private OperatorTestEnvironment.Result render(OperatorTestEnvironment operator,boolean database,Path archive,Path plan,String hash,String allow)throws Exception {
        return operator.run(database,"render-sql","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash,"--allow-plaintext",allow);
    }
    private static void assertBefore(OracleTestFixture fixture)throws Exception {
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT ID,NOTE FROM "+q(fixture,"_TP")+" ORDER BY ID")){assertTrue(rows.next());assertEquals(90,rows.getInt(1));assertEquals("before-update",rows.getString(2));assertTrue(rows.next());assertEquals(91,rows.getInt(1));assertEquals("keep-reuse",rows.getString(2));assertFalse(rows.next());}
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT COUNT(*) FROM "+q(fixture,"_TC"))){assertTrue(rows.next());assertEquals(1,rows.getInt(1));}
    }
    private static ColumnRule number(String name){return new ColumnRule(name,OracleType.NUMBER,false,true,false,false);}
    private static String q(OracleTestFixture fixture,String suffix){return fixture.qualified(fixture.table(suffix));}
}
