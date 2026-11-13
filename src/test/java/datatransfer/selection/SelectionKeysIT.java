package datatransfer.selection;

import datatransfer.model.*;
import datatransfer.oracle.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static datatransfer.oracle.OracleTestFixture.column;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Birleşik PK, unique referansı, kısmi NULL FK ve tarih anahtarlarını gerçek Oracle seçimiyle sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SelectionKeysIT {
    private OracleTestFixture fixture;
    private OracleSession session;
    private Profile profile;
    @BeforeAll void setup() throws Exception {
        fixture=new OracleTestFixture();session=new OracleSession(fixture.connection());
        fixture.createTable("_KP","TENANT NUMBER NOT NULL, CODE VARCHAR2(20 CHAR) NOT NULL, ALT CHAR(4 CHAR) NOT NULL, PRIMARY KEY(TENANT,CODE), UNIQUE(TENANT,ALT)");
        fixture.createTable("_KC","ID NUMBER PRIMARY KEY, TENANT NUMBER, ALT CHAR(4 CHAR), FOREIGN KEY(TENANT,ALT) REFERENCES "+q("_KP")+"(TENANT,ALT)");
        fixture.createTable("_KT","EVENT_TIME TIMESTAMP(9) PRIMARY KEY, DAY_VALUE DATE NOT NULL, RAW_ID RAW(16) NOT NULL, UNIQUE(DAY_VALUE,RAW_ID)");
        fixture.createTable("_Quoted Table","\"Mixed Key\" NUMBER PRIMARY KEY, \"İsim Alanı\" NVARCHAR2(30)");
        fixture.execute("INSERT INTO "+q("_KP")+" VALUES(1,'İstanbul','AB')");
        fixture.execute("INSERT INTO "+q("_KP")+" VALUES(2,'Ankara','AB')");
        fixture.execute("INSERT INTO "+q("_KC")+" VALUES(10,1,'AB')");fixture.execute("INSERT INTO "+q("_KC")+" VALUES(11,NULL,'AB')");
        fixture.execute("INSERT INTO "+q("_KT")+" VALUES(TIMESTAMP '2026-02-03 04:05:06.123456789',TO_DATE('2026-02-03 04:05:06','YYYY-MM-DD HH24:MI:SS'),HEXTORAW('00FFAA'))");
        fixture.execute("INSERT INTO "+q("_Quoted Table")+" VALUES(1,N'Çağrı')");
        fixture.connection().commit();
        var parent=new TableProfile(fixture.table("_KP"),fixture.table("_KP"),new StableKey(KeyKind.PRIMARY_KEY,List.of("TENANT","CODE")),
            List.of(column("TENANT",OracleType.NUMBER,false,false),column("CODE",OracleType.VARCHAR2,false,false),column("ALT",OracleType.CHAR,false,false)),List.of(),new IdStrategy(IdStrategyType.PRESERVE,null));
        var child=fixture.profileTable("_KC",List.of("ID"),List.of(column("ID",OracleType.NUMBER,false,true),column("TENANT",OracleType.NUMBER,true,false),column("ALT",OracleType.CHAR,true,false)));
        var relation=new Relation("unique-parent",child.table(),List.of("TENANT","ALT"),parent.table(),List.of("TENANT","ALT"),RelationDirection.CHILD_TO_PARENT);
        profile=new Profile(1,"composite-selection",List.of(child,parent),List.of(new RootSelection(child.table(),List.of(new FilterPredicate("ID",FilterOperator.IN,
            List.of(new OracleValue(OracleType.NUMBER,"10"),new OracleValue(OracleType.NUMBER,"11")))),List.of(List.of("unique-parent")))),List.of(relation),null);
        for(String suffix:List.of("_KP","_KC","_KT","_Quoted Table"))fixture.awaitFlashbackReady(suffix);
    }
    @AfterAll void cleanup() throws Exception { if(fixture!=null)fixture.close(); }
    @Test void followsCompositeUniqueReferenceAndKeepsTypedPrimaryKey() throws Exception {
        try(var result=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))) {
            assertEquals(3,result.rows().size());
            var parent=result.rows().keySet().stream().filter(id->id.table().equals(fixture.table("_KP"))).findFirst().orElseThrow();
            assertEquals(List.of("TENANT","CODE"),parent.key().columns());
            assertEquals(List.of(new OracleValue(OracleType.NUMBER,"1"),new OracleValue(OracleType.VARCHAR2,"İstanbul")),parent.key().values());
            var values=new ArrayList<String>();result.readRow(parent,List.of("ALT"),row->values.add(row.getString(1)));assertEquals(List.of("AB  "),values);
        }
    }
    @Test void selectsTimestampKeyUsingDateAndRawFiltersWithoutRounding() throws Exception {
        var table=fixture.profileTable("_KT",List.of("EVENT_TIME"),List.of(column("EVENT_TIME",OracleType.TIMESTAMP,false,true),column("DAY_VALUE",OracleType.DATE,false,false),column("RAW_ID",OracleType.RAW,false,false)));
        var typed=new Profile(1,"temporal-selection",List.of(table),List.of(new RootSelection(table.table(),List.of(
            new FilterPredicate("DAY_VALUE",FilterOperator.EQ,List.of(new OracleValue(OracleType.DATE,"2026-02-03T04:05:06"))),
            new FilterPredicate("RAW_ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.RAW,"00FFAA")))),List.of())),List.of(),null);
        try(var result=new SelectionPlanner().select(session,typed,new OracleMetadataReader().inspect(session,typed))) {
            assertEquals(1,result.rows().size());var id=result.rows().keySet().iterator().next();
            assertEquals(new OracleValue(OracleType.TIMESTAMP,"2026-02-03T04:05:06.123456789"),id.key().values().getFirst());
            var values=new ArrayList<String>();result.readRow(id,List.of("RAW_ID"),row->values.add(HexFormat.of().formatHex(row.getBytes(1))));
            assertEquals(List.of("00ffaa"),values);
        }
    }
    @Test void selectsQuotedTableAndColumnsWithNationalCharacterFilter() throws Exception {
        var table=fixture.profileTable("_Quoted Table",List.of("Mixed Key"),List.of(column("Mixed Key",OracleType.NUMBER,false,true),column("İsim Alanı",OracleType.NVARCHAR2,true,false)));
        var quoted=new Profile(1,"quoted-selection",List.of(table),List.of(new RootSelection(table.table(),List.of(
            new FilterPredicate("İsim Alanı",FilterOperator.EQ,List.of(new OracleValue(OracleType.NVARCHAR2,"Çağrı")))),List.of())),List.of(),null);
        quoted=new datatransfer.profile.ProfileLoader().parse(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(quoted));
        try(var result=new SelectionPlanner().select(session,quoted,new OracleMetadataReader().inspect(session,quoted))) {
            assertEquals(1,result.rows().size());var id=result.rows().keySet().iterator().next();
            assertEquals(List.of("Mixed Key"),id.key().columns());
            var values=new ArrayList<String>();result.readRow(id,List.of("İsim Alanı"),row->values.add(row.getNString(1)));
            assertEquals(List.of("Çağrı"),values);
        }
    }
    private String q(String suffix) { return fixture.qualified(fixture.table(suffix)); }
}
