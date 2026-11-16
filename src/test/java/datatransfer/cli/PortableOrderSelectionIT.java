package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.archive.*;
import datatransfer.model.*;
import datatransfer.oracle.OracleTestFixture;
import datatransfer.recovery.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer paket komutlarıyla yalnız iki siparişi ve izinli bağımlılıklarını taşır.
 * Gerçek Oracle fixture verisinde ortak parent, yeni ID, birleşik child anahtarı ve eski hedefi bağımsız okur.
 * Seçimin bütün müşteri siparişlerine genişlemesini ve FK eşlemesinin kaybolmasını yakalar.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
class PortableOrderSelectionIT {
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();

    @Test void transfersOnlyTwoSelectedOrdersAndRemapsTheirSharedDependencies()throws Exception {
        String launcher=System.getProperty("odt.test.launcher");assertNotNull(launcher,"Kabul için açılmış paketin odt.test.launcher yolu gerekli.");
        assertTrue(Files.isRegularFile(Path.of(launcher)));
        try(var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            prepare(fixture);
            var tables=List.of(parent(fixture,"C",List.of(number("ID"),text("CODE"))),parent(fixture,"P",List.of(number("ID"),text("CODE"))),
                parent(fixture,"O",List.of(number("ID"),number("CUSTOMER_ID"),text("CODE"))),
                new TableProfile(fixture.table("_LS"),fixture.table("_LT"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ORDER_ID","LINE_NO")),
                    List.of(number("ORDER_ID"),number("LINE_NO"),number("PRODUCT_ID"),number("LINE_VALUE")),List.of(),new IdStrategy(IdStrategyType.COMPOSITE,null)));
            var relations=List.of(relation(fixture,"order-customer","O","CUSTOMER_ID","C","ID",RelationDirection.CHILD_TO_PARENT),
                relation(fixture,"order-lines","O","ID","L","ORDER_ID",RelationDirection.PARENT_TO_CHILD),
                relation(fixture,"line-product","L","PRODUCT_ID","P","ID",RelationDirection.CHILD_TO_PARENT),
                relation(fixture,"customer-orders","C","ID","O","CUSTOMER_ID",RelationDirection.PARENT_TO_CHILD));
            var profile=new Profile(1,"portable-selected-orders",tables,List.of(new RootSelection(fixture.table("_OS"),
                List.of(new FilterPredicate("ID",FilterOperator.IN,List.of(new OracleValue(OracleType.NUMBER,"101"),new OracleValue(OracleType.NUMBER,"102")))),
                List.of(List.of("order-customer"),List.of("order-lines","line-product")))),relations,TransferLimits.defaults());
            Path selected=directory.resolve("profile.json"),archive=directory.resolve("source.odtp"),preview=directory.resolve("preview.odto"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odto");
            json.writeValue(selected.toFile(),profile);
            var exported=operator.run(true,"export","--config",operator.config.toString(),"--profile",selected.toString(),"--output",archive.toString());
            assertEquals(0,exported.code(),exported.error());assertEquals(6,json.readTree(exported.output()).get("rowCount").asInt());
            try(var keys=new Pkcs12KeyProvider(directory.resolve("package.p12"),operator.password.toCharArray());var source=new PackageVerifier().verify(archive,keys)) {
                assertEquals(Set.of("1"),ids(source,fixture,"C"));assertEquals(Set.of("7"),ids(source,fixture,"P"));assertEquals(Set.of("101","102"),ids(source,fixture,"O"));
                var lines=new HashSet<String>();source.forEachRow(row->{if(row.id().table().equals(fixture.table("_LS")))lines.add(row.values().get("ORDER_ID").value()+"/"+row.values().get("LINE_NO").value());});
                assertEquals(Set.of("101/1","102/1"),lines);
            }
            var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());assertEquals(0,scanned.code(),scanned.error());
            var lines=new StringBuilder(json.writeValueAsString(Map.of("formatVersion",1,"revision",1,"previewHash",json.readTree(scanned.output()).get("previewHash").asText()))).append('\n');
            for(int index=1;index<=6;index++)lines.append("{\"rowNumber\":").append(index).append(",\"action\":\"INSERT_NEW\",\"candidateNumber\":null,\"updateColumns\":[],\"nullOverwriteColumns\":[]}\n");
            Files.writeString(choices,lines);
            var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());assertEquals(0,decided.code(),decided.error());
            String hash=json.readTree(decided.output()).get("planHash").asText();
            var applied=operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash);assertEquals(0,applied.code(),applied.error());
            var result=json.readTree(applied.output());assertEquals("COMMITTED",result.get("outcome").asText());assertTrue(result.get("journalRecorded").asBoolean());assertTarget(fixture);
            Path journal=operator.workspace.resolve("runs").resolve(result.get("runId").asText()).resolve("journal.odtj");
            try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray())) {
                var recovered=new RunRecovery().load(journal,keys);assertEquals(RunState.COMMITTED,recovered.state());assertEquals(6,recovered.allocations().size());assertEquals(6,recovered.mappings().size());assertEquals(6,recovered.afterImages().size());
            }
            var reconciled=operator.run(true,"reconcile","--config",operator.config.toString(),"--journal",journal.toString());assertEquals(0,reconciled.code(),reconciled.error());assertEquals("OBSERVED_AFTER",json.readTree(reconciled.output()).get("observation").asText());
            assertEquals(3,operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",hash).code());assertTarget(fixture);
            assertEquals(101,next(fixture,"C"));assertEquals(101,next(fixture,"P"));assertEquals(102,next(fixture,"O"));
            assertEquals(4,count(fixture,"_OS"));assertEquals(4,count(fixture,"_LS"));assertEquals(2,count(fixture,"_CS"));assertEquals(3,count(fixture,"_PS"));
            assertFalse(applied.output().contains("source-order-"));assertFalse(applied.output().contains("target-order"));
        }
    }
    private static void prepare(OracleTestFixture fixture)throws Exception {
        for(String side:List.of("S","T")) {
            for(String kind:List.of("C","P"))fixture.createTableWithImmediateSegments("_"+kind+side,"ID NUMBER PRIMARY KEY,CODE VARCHAR2(40 CHAR) NOT NULL UNIQUE");
            fixture.createTableWithImmediateSegments("_O"+side,"ID NUMBER PRIMARY KEY,CUSTOMER_ID NUMBER NOT NULL,CODE VARCHAR2(40 CHAR) NOT NULL UNIQUE,FOREIGN KEY(CUSTOMER_ID) REFERENCES "+q(fixture,"_C"+side)+"(ID)");
            fixture.createTableWithImmediateSegments("_L"+side,"ORDER_ID NUMBER NOT NULL,LINE_NO NUMBER NOT NULL,PRODUCT_ID NUMBER NOT NULL,LINE_VALUE NUMBER NOT NULL,PRIMARY KEY(ORDER_ID,LINE_NO),FOREIGN KEY(ORDER_ID) REFERENCES "+q(fixture,"_O"+side)+"(ID),FOREIGN KEY(PRODUCT_ID) REFERENCES "+q(fixture,"_P"+side)+"(ID)");
        }
        for(String kind:List.of("C","P","O"))fixture.createSequence("_"+kind+"Q");
        fixture.execute("INSERT INTO "+q(fixture,"_CS")+" VALUES(1,'source-shared-customer')");fixture.execute("INSERT INTO "+q(fixture,"_CS")+" VALUES(2,'source-other-customer')");
        for(int id:List.of(7,8,9))fixture.execute("INSERT INTO "+q(fixture,"_PS")+" VALUES("+id+",'source-product-"+id+"')");
        for(int id:List.of(101,102,103,104)) {
            fixture.execute("INSERT INTO "+q(fixture,"_OS")+" VALUES("+id+","+(id==104?2:1)+",'source-order-"+id+"')");
            fixture.execute("INSERT INTO "+q(fixture,"_LS")+" VALUES("+id+",1,"+(id<=102?7:id==103?8:9)+","+(id==101?1001:id==102?1002:id==103?1003:1004)+")");
        }
        fixture.execute("INSERT INTO "+q(fixture,"_CT")+" VALUES(1,'target-customer')");fixture.execute("INSERT INTO "+q(fixture,"_PT")+" VALUES(7,'target-product')");
        fixture.execute("INSERT INTO "+q(fixture,"_OT")+" VALUES(900,1,'target-order')");fixture.execute("INSERT INTO "+q(fixture,"_LT")+" VALUES(900,9,7,9)");fixture.connection().commit();
        for(String suffix:List.of("_CS","_PS","_OS","_LS","_CT","_PT","_OT","_LT"))fixture.awaitFlashbackReady(suffix);
    }
    private static void assertTarget(OracleTestFixture fixture)throws Exception {
        assertEquals(2,count(fixture,"_CT"));assertEquals(2,count(fixture,"_PT"));assertEquals(3,count(fixture,"_OT"));assertEquals(3,count(fixture,"_LT"));
        String sql="SELECT o.ID,o.CODE,c.ID,c.CODE,l.LINE_NO,l.LINE_VALUE,p.ID,p.CODE FROM "+q(fixture,"_OT")+" o JOIN "+q(fixture,"_CT")+" c ON c.ID=o.CUSTOMER_ID JOIN "+q(fixture,"_LT")+" l ON l.ORDER_ID=o.ID JOIN "+q(fixture,"_PT")+" p ON p.ID=l.PRODUCT_ID ORDER BY o.CODE";
        try(var query=fixture.connection().createStatement();var rows=query.executeQuery(sql)) {
            var orderIds=new HashSet<Integer>();
            for(int index=0;index<2;index++) {
                assertTrue(rows.next());orderIds.add(rows.getInt(1));assertEquals(index==0?"source-order-101":"source-order-102",rows.getString(2));assertEquals(100,rows.getInt(3));assertEquals("source-shared-customer",rows.getString(4));
                assertEquals(1,rows.getInt(5));assertEquals(index==0?1001:1002,rows.getInt(6));assertEquals(100,rows.getInt(7));assertEquals("source-product-7",rows.getString(8));
            }
            assertEquals(Set.of(100,101),orderIds);assertTrue(rows.next());assertEquals(900,rows.getInt(1));assertEquals("target-order",rows.getString(2));assertEquals(1,rows.getInt(3));assertEquals("target-customer",rows.getString(4));
            assertEquals(9,rows.getInt(5));assertEquals(9,rows.getInt(6));assertEquals(7,rows.getInt(7));assertEquals("target-product",rows.getString(8));assertFalse(rows.next());
        }
    }
    private static Set<String> ids(VerifiedPackage source,OracleTestFixture fixture,String kind){var ids=new HashSet<String>();for(var id:source.rowIds())if(id.table().equals(fixture.table("_"+kind+"S")))ids.add(id.key().values().getFirst().value());return ids;}
    private static int count(OracleTestFixture fixture,String suffix)throws Exception {try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT COUNT(*) FROM "+q(fixture,suffix))){assertTrue(rows.next());return rows.getInt(1);}}
    private static int next(OracleTestFixture fixture,String kind)throws Exception {try(var query=fixture.connection().createStatement();var rows=query.executeQuery("SELECT "+q(fixture,"_"+kind+"Q")+".NEXTVAL FROM DUAL")){assertTrue(rows.next());return rows.getInt(1);}}
    private static TableProfile parent(OracleTestFixture fixture,String kind,List<ColumnRule> columns){return new TableProfile(fixture.table("_"+kind+"S"),fixture.table("_"+kind+"T"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),columns,List.of("CODE"),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_"+kind+"Q")));}
    private static Relation relation(OracleTestFixture fixture,String name,String from,String fromColumn,String to,String toColumn,RelationDirection direction){return new Relation(name,fixture.table("_"+from+"S"),List.of(fromColumn),fixture.table("_"+to+"S"),List.of(toColumn),direction);}
    private static ColumnRule number(String name){return new ColumnRule(name,OracleType.NUMBER,false,true,false,false);}
    private static ColumnRule text(String name){return new ColumnRule(name,OracleType.VARCHAR2,false,true,false,true);}
    private static String q(OracleTestFixture fixture,String suffix){return fixture.qualified(fixture.table(suffix));}
}
