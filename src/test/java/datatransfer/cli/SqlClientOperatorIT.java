package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.archive.*;
import datatransfer.conflict.*;
import datatransfer.model.*;
import datatransfer.oracle.OracleTestFixture;
import datatransfer.recovery.*;
import datatransfer.sqlclient.ClientExecutable;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer komut akışını iki gerçek SQL istemcisinde yeni ID ve bileşik çocuk anahtarıyla sınar.
 * Commit edilen fixture verisini bağımsız JDBC sorguları ve şifreli günlük okuyucusuyla doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class SqlClientOperatorIT {
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();
    @ParameterizedTest @EnumSource(ClientExecutable.Kind.class)
    void commitsMixedDecisionsAndPreservesChildReferences(ClientExecutable.Kind kind)throws Exception {
        try(var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            String parent="ID NUMBER PRIMARY KEY,CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(40 CHAR)";
            fixture.createTable("_SP",parent);fixture.createTableWithImmediateSegments("_TP",parent);fixture.createSequence("_SQ");
            for(String side:List.of("S","T"))fixture.createTableWithImmediateSegments("_"+side+"C","P_ID NUMBER NOT NULL,LINE_NO NUMBER NOT NULL,PRIMARY KEY(P_ID,LINE_NO),FOREIGN KEY(P_ID) REFERENCES "+q(fixture,"_"+side+"P")+"(ID)");
            for(int id=1;id<=3;id++) {
                fixture.execute("INSERT INTO "+q(fixture,"_SP")+" VALUES("+id+",'code"+id+"','incoming-"+id+"')");
                fixture.execute("INSERT INTO "+q(fixture,"_SC")+" VALUES("+id+",1)");
            }
            fixture.execute("INSERT INTO "+q(fixture,"_TP")+" VALUES(1,'unrelated','preserve-unrelated')");
            fixture.execute("INSERT INTO "+q(fixture,"_TP")+" VALUES(90,'code2','preserve-reuse')");
            fixture.execute("INSERT INTO "+q(fixture,"_TP")+" VALUES(91,'code3','old-update')");
            fixture.execute("INSERT INTO "+q(fixture,"_TC")+" VALUES(90,77)");fixture.connection().commit();
            for(String suffix:List.of("_SP","_SC","_TP","_TC"))fixture.awaitFlashbackReady(suffix);
            var tables=List.of(new TableProfile(fixture.table("_SP"),fixture.table("_TP"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),
                List.of(number("ID"),new ColumnRule("CODE",OracleType.VARCHAR2,false,true,false,true),new ColumnRule("NOTE",OracleType.VARCHAR2,true,true,false,false)),List.of("CODE"),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_SQ"))),
                new TableProfile(fixture.table("_SC"),fixture.table("_TC"),new StableKey(KeyKind.PRIMARY_KEY,List.of("P_ID","LINE_NO")),List.of(number("P_ID"),number("LINE_NO")),List.of(),new IdStrategy(IdStrategyType.COMPOSITE,null)));
            var relation=new Relation("children",fixture.table("_SP"),List.of("ID"),fixture.table("_SC"),List.of("P_ID"),RelationDirection.PARENT_TO_CHILD);
            var profile=new Profile(1,"native-operator",tables,List.of(new RootSelection(fixture.table("_SP"),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of(List.of("children")))),List.of(relation),TransferLimits.defaults());
            Path selection=directory.resolve("profile.json"),archive=directory.resolve("source.odtp"),preview=directory.resolve("preview.odto"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odto");json.writeValue(selection.toFile(),profile);
            var exported=operator.run(true,"export","--config",operator.config.toString(),"--profile",selection.toString(),"--output",archive.toString());assertEquals(0,exported.code(),exported.error());assertEquals(6,json.readTree(exported.output()).get("rowCount").asInt());
            var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,scanned.code(),scanned.error());
            var lines=new StringBuilder(json.writeValueAsString(Map.of("formatVersion",1,"revision",1,"previewHash",json.readTree(scanned.output()).get("previewHash").asText()))).append('\n');
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray());var document=new OperatorDocumentStore().open(preview,OperatorDocumentStore.Kind.PREVIEW,keys,1024*1024);var input=document.openStream()) {
                var stored=new PreviewCodec().read(input,1024*1024);int index=0;
                for(var row:stored.rows().entrySet()) {
                    String action="INSERT_NEW";Integer candidate=null;var columns=List.<String>of();
                    if(row.getKey().table().equals(fixture.table("_SP"))) {
                        String id=row.getKey().key().values().getFirst().value();
                        if(id.equals("2")){action="SKIP_REUSE";candidate=1;}else if(id.equals("3")){action="UPDATE";candidate=1;columns=List.of("NOTE");}
                    }
                    var choice=new LinkedHashMap<String,Object>();choice.put("rowNumber",++index);choice.put("action",action);choice.put("candidateNumber",candidate);choice.put("updateColumns",columns);choice.put("nullOverwriteColumns",List.of());lines.append(json.writeValueAsString(choice)).append('\n');
                }
            }
            Files.writeString(choices,lines);var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());assertEquals(0,decided.code(),decided.error());
            String hash=json.readTree(decided.output()).get("planHash").asText();String mode=kind.name().toLowerCase(Locale.ROOT);
            String client=json.readTree(Path.of(".local/tools/clients.json").toFile()).get(mode).get("path").asText();
            var unconfirmed=operator.run(false,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan","0".repeat(64),"--mode",mode,"--client",directory.resolve("missing-client.exe").toString());
            assertEquals(2,unconfirmed.code());assertFalse(Files.exists(operator.workspace));
            var applied=operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash,"--mode",mode,"--client",client);
            assertEquals(0,applied.code(),applied.error());var result=json.readTree(applied.output());assertEquals("COMMITTED",result.get("outcome").asText());assertTrue(result.get("journalRecorded").asBoolean());
            try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT p.ID,p.NOTE,c.LINE_NO FROM "+q(fixture,"_TP")+" p JOIN "+q(fixture,"_TC")+" c ON c.P_ID=p.ID WHERE c.LINE_NO=1 ORDER BY p.CODE")) {
                for(int index=0;index<3;index++){assertTrue(rows.next());assertEquals(new int[]{100,90,91}[index],rows.getInt(1));assertEquals(List.of("incoming-1","preserve-reuse","incoming-3").get(index),rows.getString(2));assertEquals(1,rows.getInt(3));}assertFalse(rows.next());
            }
            try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT COUNT(*) FROM "+q(fixture,"_TC")+" WHERE P_ID=90 AND LINE_NO=77")){assertTrue(rows.next());assertEquals(1,rows.getInt(1));}
            try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT NOTE FROM "+q(fixture,"_TP")+" WHERE ID=1")){assertTrue(rows.next());assertEquals("preserve-unrelated",rows.getString(1));}
            try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT COUNT(*) FROM "+q(fixture,"_SP")+" p JOIN "+q(fixture,"_SC")+" c ON p.ID=c.P_ID WHERE c.LINE_NO=1 AND p.NOTE='incoming-'||TO_CHAR(p.ID)")){assertTrue(rows.next());assertEquals(3,rows.getInt(1));}
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray())) {
                var recovered=new RunRecovery().load(operator.workspace.resolve("runs").resolve(result.get("runId").asText()).resolve("journal.odtj"),keys);
                assertEquals(RunState.COMMITTED,recovered.state());assertEquals(6,recovered.fixedMappings().size());assertEquals(6,recovered.mappings().size());
            }
            var repeat=operator.run(false,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash,"--mode",mode,"--client",client);assertEquals(3,repeat.code());
            try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT "+q(fixture,"_SQ")+".NEXTVAL FROM DUAL")){assertTrue(rows.next());assertEquals(101,rows.getInt(1));}
            assertFalse(applied.output().contains("incoming-"));assertFalse(applied.output().contains("preserve-"));
        }
    }
    private ColumnRule number(String name){return new ColumnRule(name,OracleType.NUMBER,false,true,false,false);}
    private String q(OracleTestFixture fixture,String suffix){return fixture.qualified(fixture.table(suffix));}
}
