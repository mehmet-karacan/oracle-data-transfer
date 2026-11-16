package datatransfer.cli;

import com.fasterxml.jackson.databind.*;
import datatransfer.archive.*;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer etkileşimli kararlarını gerçek Oracle paketi ve betiklenmiş konsol girdisiyle sınar.
 * Beş eylemin sonucunu şifreli plandan ve JDBC uygulaması sonrası gerçek hedef kayıtlarından doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InteractiveDecisionOperatorIT {
    @TempDir static Path directory;
    private OracleTestFixture fixture;private OperatorTestEnvironment operator;
    private Path archive,preview;private final Map<Integer,Integer> numbers=new HashMap<>();private int child;
    private final ObjectMapper json=new ObjectMapper();
    private final String sourceValue="source-private-1\u001b[31m\n"+"😀".repeat(260);

    @BeforeAll void prepare()throws Exception {
        fixture=new OracleTestFixture();operator=new OperatorTestEnvironment(directory);
        String definition="ID NUMBER PRIMARY KEY,CODE VARCHAR2(20 CHAR) NOT NULL UNIQUE,NOTE VARCHAR2(1000 CHAR)";
        fixture.createTable("_IS",definition);fixture.createTableWithImmediateSegments("_IT",definition);fixture.createSequence("_IQ");
        fixture.createTable("_IC","P_ID NUMBER NOT NULL,LINE_NO NUMBER NOT NULL,PRIMARY KEY(P_ID,LINE_NO),FOREIGN KEY(P_ID) REFERENCES "+q("_IS")+"(ID)");
        fixture.createTableWithImmediateSegments("_ID","P_ID NUMBER NOT NULL,LINE_NO NUMBER NOT NULL,PRIMARY KEY(P_ID,LINE_NO),FOREIGN KEY(P_ID) REFERENCES "+q("_IT")+"(ID)");
        try(var insert=fixture.connection().prepareStatement("INSERT INTO "+q("_IS")+" VALUES(?,?,?)")) {
            for(int id=1;id<=45;id++){insert.setInt(1,id);insert.setString(2,"code"+id);insert.setString(3,id==3?null:id==1?sourceValue:"source-private-"+id);insert.executeUpdate();}
        }
        fixture.execute("INSERT INTO "+q("_IC")+" VALUES(1,1)");
        fixture.execute("INSERT INTO "+q("_IT")+" VALUES(1,'unrelated','keep-unrelated')");
        fixture.execute("INSERT INTO "+q("_IT")+" VALUES(90,'code2','keep-reuse')");
        fixture.execute("INSERT INTO "+q("_IT")+" VALUES(91,'code3','target-private-value')");fixture.connection().commit();
        for(String suffix:List.of("_IS","_IT","_IC","_ID"))fixture.awaitFlashbackReady(suffix);
        var parent=new TableProfile(fixture.table("_IS"),fixture.table("_IT"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),List.of(
            number("ID"),new ColumnRule("CODE",OracleType.VARCHAR2,false,true,false,true),new ColumnRule("NOTE",OracleType.VARCHAR2,true,true,false,false)),List.of("CODE"),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_IQ")));
        var detail=new TableProfile(fixture.table("_IC"),fixture.table("_ID"),new StableKey(KeyKind.PRIMARY_KEY,List.of("P_ID","LINE_NO")),List.of(number("P_ID"),number("LINE_NO")),List.of(),new IdStrategy(IdStrategyType.COMPOSITE,null));
        var relation=new Relation("children",parent.table(),List.of("ID"),detail.table(),List.of("P_ID"),RelationDirection.PARENT_TO_CHILD);
        var profile=new Profile(1,"interactive-test",List.of(parent,detail),List.of(new RootSelection(parent.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of(List.of("children")))),List.of(relation),TransferLimits.defaults());
        Path profilePath=directory.resolve("selection.json");json.writeValue(profilePath.toFile(),profile);archive=directory.resolve("package.odt");preview=directory.resolve("preview.odt");
        var exported=operator.run(true,"export","--config",operator.config.toString(),"--profile",profilePath.toString(),"--output",archive.toString());assertEquals(0,exported.code(),exported.error());
        var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,scanned.code(),scanned.error());
        try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray());var document=new OperatorDocumentStore().open(preview,OperatorDocumentStore.Kind.PREVIEW,keys,1_048_576);var input=document.openStream()) {
            var stored=new PreviewCodec().read(input,1_048_576);int index=0;
            for(var id:stored.rows().keySet()){index++;if(id.table().equals(parent.table()))numbers.put(Integer.parseInt(id.key().values().getFirst().value()),index);else child=index;}
        }
    }
    @AfterAll void close()throws Exception {if(operator!=null)operator.close();if(fixture!=null)fixture.close();}

    @Test void reviewsEditsAndConfirmsAllActionsWithoutWritingUntilSeparateApply()throws Exception {
        Path plan=directory.resolve("confirmed.odt");int first=numbers.get(1),third=numbers.get(3),fifth=numbers.get(5);
        var terminal=new ScriptedTerminal(plan,"finish","list 1","list 2","list 3","row "+third,
            "show "+third+" candidate 1","\"NOTE\"","NO",
            "show "+third+" candidate 1","\"NOTE\"","SHOW "+third,
            "show "+first+" source","\"NOTE\"","SHOW "+first,
            "choose "+first+" INSERT_NEW","choose "+numbers.get(2)+" SKIP_REUSE","1",
            "choose "+third+" UPDATE","1","[\"NOTE\"]","[]",
            "choose "+numbers.get(4)+" INSERT_PRESERVE","choose "+fifth+" SKIP_EXCLUDE","choose "+child+" INSERT_NEW",
            "finish","choose "+third+" UPDATE","1","[\"NOTE\"]","[\"NOTE\"]",
            "choose "+first+" SKIP_EXCLUDE","finish","choose "+first+" INSERT_NEW","finish","wrong-confirmation",
            "clear "+fifth,"finish","choose "+fifth+" SKIP_EXCLUDE","finish","<HASH>");
        for(int id=45;id>=6;id--)terminal.answers.addFirst("choose "+numbers.get(id)+" SKIP_EXCLUDE");
        var decided=operator.interactive(terminal,args(plan));assertEquals(0,decided.code(),decided.error());assertTrue(Files.exists(plan));assertTrue(terminal.answers.isEmpty());
        assertTrue(terminal.output.contains("DECISION_REQUIRED"));assertTrue(terminal.output.contains("NULL_OVERWRITE_REQUIRED"));assertTrue(terminal.output.contains("CONFIRMATION_REQUIRED"));
        assertTrue(terminal.output.contains("EXCLUDED_PARENT"));
        assertTrue(terminal.output.contains("target-private-value"));assertTrue(terminal.output.contains("source-private-1"));
        assertFalse(terminal.output.contains("\u001b"));
        var events=terminal.output.lines().map(line->{try{return json.readTree(line);}catch(IOException failure){throw new AssertionError(failure);}}).toList();
        var page=events.stream().filter(e->e.path("kind").asText().equals("PAGE")&&e.path("page").asInt()==2).findFirst().orElseThrow();
        assertEquals(20,page.path("rows").size());assertEquals(21,page.path("rows").get(0).path("rowNumber").asInt());assertEquals(40,page.path("rows").get(19).path("rowNumber").asInt());
        var lastPage=events.stream().filter(e->e.path("kind").asText().equals("PAGE")&&e.path("page").asInt()==3).findFirst().orElseThrow();assertEquals(6,lastPage.path("rows").size());
        var value=events.stream().filter(e->e.path("kind").asText().equals("VALUE")&&e.path("side").asText().equals("source")).findFirst().orElseThrow();
        assertTrue(value.path("truncated").asBoolean());String displayed=value.path("value").asText();assertEquals(256,displayed.codePointCount(0,displayed.length()));assertTrue(sourceValue.startsWith(displayed));
        assertFalse((decided.output()+decided.error()).contains("private-"));assertFalse(Files.exists(operator.workspace));
        try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT LAST_NUMBER FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER='"+fixture.owner+"' AND SEQUENCE_NAME='"+fixture.table("_IQ").name()+"'")){assertTrue(rows.next());assertEquals(100,rows.getInt(1));}
        try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray());var document=new OperatorDocumentStore().open(plan,OperatorDocumentStore.Kind.PLAN,keys,1_048_576);var input=document.openStream()) {
            var stored=new PlanDocumentCodec().read(input,1_048_576);assertEquals(7,stored.decisions().revision());
            var actions=stored.decisions().rows().stream().collect(java.util.stream.Collectors.groupingBy(RowDecision::action,java.util.stream.Collectors.counting()));
            assertEquals(Map.of(DecisionAction.INSERT_NEW,2L,DecisionAction.INSERT_PRESERVE,1L,DecisionAction.UPDATE,1L,DecisionAction.SKIP_REUSE,1L,DecisionAction.SKIP_EXCLUDE,41L),actions);
            var update=stored.decisions().rows().stream().filter(r->r.action()==DecisionAction.UPDATE).findFirst().orElseThrow();assertEquals(Set.of("NOTE"),update.nullOverwriteColumns());assertEquals("91",update.target().key().values().getFirst().value());
        }
        var applied=operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",json.readTree(decided.output()).path("planHash").asText());assertEquals(0,applied.code(),applied.error());
        try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT ID,NOTE FROM "+q("_IT")+" ORDER BY ID")) {
            for(int id:List.of(1,4,90,91,100)){assertTrue(rows.next());assertEquals(id,rows.getInt(1));assertEquals(switch(id){case 1->"keep-unrelated";case 4->"source-private-4";case 90->"keep-reuse";case 91->null;default->sourceValue;},rows.getString(2));}assertFalse(rows.next());
        }
        try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT P_ID,LINE_NO FROM "+q("_ID"))){assertTrue(rows.next());assertEquals(100,rows.getInt(1));assertEquals(1,rows.getInt(2));assertFalse(rows.next());}
    }
    @Test void cancellationInvalidInputAndMissingTerminalNeverCreateAPlan()throws Exception {
        Path plan=directory.resolve("cancelled.odt");
        var unavailable=operator.run(false,args(plan));assertEquals(2,unavailable.code());assertFalse(Files.exists(plan));
        var terminal=new ScriptedTerminal(plan,"list 0","row 0","private-invalid-command","choose 1 INVALID","show 1 candidate 999","quit");
        var cancelled=operator.interactive(terminal,args(plan));assertEquals(0,cancelled.code(),cancelled.error());assertTrue(json.readTree(cancelled.output()).path("cancelled").asBoolean());assertFalse(Files.exists(plan));
        assertFalse(terminal.output.contains("private-invalid-command"));assertFalse(terminal.output.contains("private-value"));
        var eof=operator.interactive(new ScriptedTerminal(plan),args(plan));assertEquals(0,eof.code());assertFalse(Files.exists(plan));
        var oversized=operator.interactive(new ScriptedTerminal(plan,"x".repeat(4097)),args(plan));assertEquals(2,oversized.code());assertFalse(Files.exists(plan));
    }
    private String[] args(Path output){return new String[]{"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--interactive","true","--revision","7","--output",output.toString()};}
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
    private ColumnRule number(String name){return new ColumnRule(name,OracleType.NUMBER,false,true,false,false);}
    /**
     * İnsan girdisi sınırını betikler. Çıktı dosyasının son onaya kadar bulunmadığını her adımda denetler.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private final class ScriptedTerminal implements InteractiveDecisionConsole.Terminal {
        private final ArrayDeque<String> answers=new ArrayDeque<>();private final Path plan;private String output="",lastHash;
        ScriptedTerminal(Path plan,String...answers){this.plan=plan;this.answers.addAll(List.of(answers));}
        public String readLine(String prompt)throws IOException {
            assertFalse(Files.exists(plan));String answer=answers.poll();
            if("NO".equals(answer)){assertFalse(output.contains("target-private-value"));assertFalse(output.contains("source-private-1"));}
            return "<HASH>".equals(answer)?Objects.requireNonNull(lastHash):answer;
        }
        public void writeLine(String value)throws IOException {
            output+=value+"\n";var node=json.readTree(value);if(node.has("planHash"))lastHash=node.get("planHash").asText();
        }
    }
}
