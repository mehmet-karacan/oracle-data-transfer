package datatransfer.oracle;

import datatransfer.model.*;
import org.junit.jupiter.api.*;
import java.util.*;
import java.sql.Connection;
import static datatransfer.oracle.OracleTestFixture.column;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer metadata okuyucusunu gerçek Oracle üzerindeki izole fixture ile sınar.
 * Birleşik anahtar, identity, trigger ve profil tutarsızlıkları iş verisine dokunmadan doğrulanır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OracleMetadataIT {
    private OracleTestFixture fixture;
    private OracleSession session;
    private final OracleMetadataReader reader = new OracleMetadataReader();
    private final OracleCapabilities capabilities = new OracleCapabilities();

    @BeforeAll void setup() throws Exception {
        fixture = new OracleTestFixture();
        fixture.createTable("_P", "TENANT_ID NUMBER NOT NULL, ID NUMBER(18,0) NOT NULL, CODE VARCHAR2(20 CHAR) NOT NULL, "
            + "LABEL VARCHAR2(40 CHAR) DEFAULT 'new', HIDDEN_LABEL VARCHAR2(10) INVISIBLE, CALC NUMBER GENERATED ALWAYS AS (ID*2) VIRTUAL, "
            + "PRIMARY KEY (TENANT_ID,ID), UNIQUE(TENANT_ID,CODE)");
        fixture.createTable("_C", "ID NUMBER PRIMARY KEY, P_TENANT NUMBER, P_ID NUMBER, "
            + "CONSTRAINT " + fixture.prefix + "_FK FOREIGN KEY(P_TENANT,P_ID) REFERENCES " + fixture.qualified(fixture.table("_P"))
            + "(TENANT_ID,ID) DEFERRABLE INITIALLY IMMEDIATE");
        fixture.createTable("_U", "ID NUMBER PRIMARY KEY, TENANT_ID NUMBER NOT NULL, CODE VARCHAR2(20 CHAR) NOT NULL, "
            + "FOREIGN KEY(TENANT_ID,CODE) REFERENCES " + fixture.qualified(fixture.table("_P")) + "(TENANT_ID,CODE)");
        fixture.createTable("_N", "ID NUMBER NOT NULL, CONSTRAINT " + fixture.prefix + "_NPK PRIMARY KEY(ID) DISABLE");
        fixture.createTable("_I", "ID NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY, LABEL VARCHAR2(20)");
        fixture.createTable("_Q", "\"Mixed Value\" NUMBER PRIMARY KEY, PAYLOAD BLOB");
        fixture.createTable("_X", "ID NUMBER PRIMARY KEY, BAD BFILE");
        fixture.createTable("_F", "ID NUMBER PRIMARY KEY, CODE VARCHAR2(20)");
        fixture.createIndex("_FI", "ON " + fixture.qualified(fixture.table("_F")) + " (UPPER(CODE))");
        fixture.createSequence("_SEQ");
        fixture.createTrigger("_TRG", "BEFORE INSERT ON " + fixture.qualified(fixture.table("_C"))
            + " FOR EACH ROW BEGIN :NEW.ID := " + fixture.qualified(fixture.table("_SEQ")) + ".NEXTVAL; END;");
        session = new OracleSession(fixture.connection());
    }
    @AfterAll void cleanup() throws Exception { if (fixture != null) fixture.close(); }

    private Profile profile() {
        var parent = fixture.profileTable("_P", List.of("TENANT_ID","ID"), List.of(
            column("TENANT_ID",OracleType.NUMBER,false,false),column("ID",OracleType.NUMBER,false,false),
            column("CODE",OracleType.VARCHAR2,false,false),column("LABEL",OracleType.VARCHAR2,true,false)));
        var child = fixture.profileTable("_C", List.of("ID"), List.of(
            column("ID",OracleType.NUMBER,false,true),column("P_TENANT",OracleType.NUMBER,true,false),column("P_ID",OracleType.NUMBER,true,false)));
        return fixture.profile(List.of(parent,child), List.of(new Relation("child-parent", child.table(),List.of("P_TENANT","P_ID"),
            parent.table(),List.of("TENANT_ID","ID"), RelationDirection.CHILD_TO_PARENT)));
    }
    private void hasIssue(CapabilityReport report, String code) {
        assertFalse(report.supported());
        assertTrue(report.issues().stream().anyMatch(i -> i.code().equals(code)), report.toString());
    }
    @Test void discoversCompositeForeignKeyAndUniqueOrder() throws Exception {
        var snapshot = reader.inspect(session, profile());
        assertTrue(snapshot.issues().isEmpty(), snapshot.issues().toString());
        var parent = snapshot.tables().get(fixture.table("_P")); assertNotNull(parent);
        assertTrue(parent.constraints().stream().anyMatch(c -> c.type().equals("P") && c.columns().equals(List.of("TENANT_ID","ID"))));
        assertTrue(parent.constraints().stream().anyMatch(c -> c.type().equals("U") && c.columns().equals(List.of("TENANT_ID","CODE"))));
        var foreign = snapshot.tables().get(fixture.table("_C")).constraints().stream().filter(c -> c.type().equals("R")).findFirst().orElseThrow();
        assertEquals(List.of("P_TENANT","P_ID"), foreign.columns());
        assertEquals(List.of("TENANT_ID","ID"), foreign.referencedColumns());
        assertEquals(fixture.table("_P"), foreign.referencedTable());
        assertTrue(foreign.deferrable()); assertFalse(foreign.initiallyDeferred());
        assertTrue(capabilities.check(snapshot,profile()).supported());
    }
    @Test void readsColumnPropertiesIncludingInvisibleAndVirtual() throws Exception {
        var table = reader.inspectTable(session, fixture.table("_P")).orElseThrow();
        assertEquals(18, table.columns().get("ID").precision());
        assertEquals(0, table.columns().get("ID").scale());
        assertEquals(40, table.columns().get("LABEL").charLength());
        assertEquals("C", table.columns().get("LABEL").charSemantics());
        assertTrue(table.columns().get("LABEL").defaultExpression().contains("new"));
        assertTrue(table.columns().get("HIDDEN_LABEL").invisible());
        assertTrue(table.columns().get("CALC").virtualColumn());
    }
    @Test void bindsTheCompleteCheckConditionPastTheVarcharViewLimit()throws Exception {
        fixture.createTable("_CHK_LONG","ID NUMBER PRIMARY KEY,NOTE VARCHAR2(200 CHAR)");
        String table=fixture.qualified(fixture.table("_CHK_LONG")),name=OracleTestFixture.quote(fixture.prefix+"_LONG_CK");
        String prefix=("NOTE <> '"+"x".repeat(100)+"' AND ").repeat(45);assertTrue(prefix.length()>4000);
        fixture.execute("ALTER TABLE "+table+" ADD CONSTRAINT "+name+" CHECK ("+prefix+"NOTE <> 'first')");
        var definition=fixture.profileTable("_CHK_LONG",List.of("ID"),List.of(column("ID",OracleType.NUMBER,false,true),column("NOTE",OracleType.VARCHAR2,true,false)));
        var profile=fixture.profile(List.of(definition),List.of());var hashes=new datatransfer.conflict.PreviewHashes();
        String before=hashes.metadata(reader.inspect(session,profile));
        fixture.execute("ALTER TABLE "+table+" DROP CONSTRAINT "+name);
        fixture.execute("ALTER TABLE "+table+" ADD CONSTRAINT "+name+" CHECK ("+prefix+"NOTE <> 'other')");
        assertNotEquals(before,hashes.metadata(reader.inspect(session,profile)));
    }
    @Test void discoversChildrenReferencingSelectedParent() throws Exception {
        var relations = reader.incomingRelations(session, fixture.table("_P"));
        assertTrue(relations.stream().anyMatch(r -> r.childTable().equals(fixture.table("_C"))
            && r.childColumns().equals(List.of("P_TENANT","P_ID")) && r.parentColumns().equals(List.of("TENANT_ID","ID"))));
    }
    @Test void connectorOpensEncryptedNativeSessionWithAutocommitDisabled() throws Exception {
        var local = new Properties();
        try (var source = java.nio.file.Files.newBufferedReader(java.nio.file.Path.of(".local/credentials.env"),java.nio.charset.StandardCharsets.UTF_8)) { local.load(source); }
        var profile = new ConnectionProfile(local.getProperty("ORACLE_HOST"),Integer.parseInt(local.getProperty("ORACLE_PORT")),
            local.getProperty("ORACLE_SERVICE_NAME"),local.getProperty("ORACLE_USER"),"local-test",OracleTransport.TCP);
        try (var opened = new OracleConnector(reference -> local.getProperty("ORACLE_PASSWORD").toCharArray()).open(profile)) {
            assertFalse(opened.connection().getAutoCommit());
            assertEquals(fixture.owner,reader.identity(opened).sessionUser());
        } finally { local.clear(); }
    }
    @Test void discoversIdentityAndTriggerWithoutConsumingSequence() throws Exception {
        long before = sequenceLastNumber();
        var identity = reader.inspectTable(session, fixture.table("_I")).orElseThrow().columns().get("ID");
        assertTrue(identity.identity()); assertEquals("ALWAYS",identity.identityGeneration());
        assertNotNull(identity.identitySequence());
        var trigger = reader.inspectTable(session, fixture.table("_C")).orElseThrow().triggers().getFirst();
        assertTrue(trigger.enabled()); assertTrue(trigger.bodyVisible());
        assertTrue(trigger.writtenColumns().contains("ID"));
        assertNotNull(reader.inspectSequence(session,fixture.table("_SEQ")).orElseThrow());
        assertEquals(before,sequenceLastNumber());
    }
    private long sequenceLastNumber() throws Exception {
        try (var statement = fixture.connection().prepareStatement("SELECT LAST_NUMBER FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER=? AND SEQUENCE_NAME=?")) {
            statement.setString(1, fixture.owner); statement.setString(2,fixture.table("_SEQ").name());
            try (var result = statement.executeQuery()) { assertTrue(result.next()); return result.getLong(1); }
        }
    }
    @Test void readsQuotedColumnAndSessionIdentity() throws Exception {
        var metadata = reader.inspectTable(session,fixture.table("_Q")).orElseThrow();
        assertTrue(metadata.columns().containsKey("Mixed Value"));
        var identity = reader.identity(session);
        assertEquals(fixture.owner,identity.sessionUser());
        assertFalse(identity.serviceName().isBlank());
        assertEquals(19,identity.databaseMajorVersion());
    }
    @Test void validatesQuotedColumnThroughJsonProfile() throws Exception {
        var table = fixture.profileTable("_Q",List.of("Mixed Value"),List.of(
            column("Mixed Value",OracleType.NUMBER,false,true),column("PAYLOAD",OracleType.BLOB,true,false)));
        String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(fixture.profile(List.of(table),List.of()));
        var parsed = assertDoesNotThrow(() -> new datatransfer.profile.ProfileLoader().parse(json));
        assertTrue(capabilities.check(reader.inspect(session,parsed),parsed).supported());
    }
    @Test void rejectsInvalidProfileBeforeAnyDatabaseAccess() {
        var invalid = new Profile(1,"invalid",List.of(),List.of(),List.of(),null);
        var noQueries = (Connection) java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},
            (proxy,method,args) -> { throw new AssertionError("Invalid profile reached database"); });
        assertThrows(datatransfer.profile.ProfileFormatException.class,() -> reader.inspect(new OracleSession(noQueries),invalid));
        assertFalse(capabilities.check(null,invalid).supported());
    }
    @Test void rejectsOmittedActualUniqueColumn() throws Exception {
        var original = profile(); var parent = original.tables().getFirst();
        var changed = new TableProfile(parent.table(),parent.target(),parent.key(),
            parent.columns().stream().filter(c -> !c.name().equals("CODE")).toList(),List.of(),parent.idStrategy());
        var candidate = fixture.profile(List.of(changed),List.of());
        hasIssue(capabilities.check(reader.inspect(session,candidate),candidate),"PROTECTED_COLUMN_MISSING");
    }
    @Test void rejectsIncompleteSnapshotInsteadOfApprovingUninspectedTables() throws Exception {
        var partial = new MetadataSnapshot(reader.identity(session),MetadataSide.SOURCE,Map.of(),Map.of(),List.of(),java.time.Instant.now());
        hasIssue(capabilities.check(partial,profile()),"TABLE_METADATA_MISSING");
    }
    @Test void validatesForeignKeyToCompositeUniqueKey() throws Exception {
        var parent = profile().tables().getFirst();
        var child = fixture.profileTable("_U",List.of("ID"),List.of(column("ID",OracleType.NUMBER,false,true),
            column("TENANT_ID",OracleType.NUMBER,false,false),column("CODE",OracleType.VARCHAR2,false,false)));
        var candidate = fixture.profile(List.of(child,parent),List.of(new Relation("unique-parent",child.table(),List.of("TENANT_ID","CODE"),
            parent.table(),List.of("TENANT_ID","CODE"),RelationDirection.CHILD_TO_PARENT)));
        assertTrue(capabilities.check(reader.inspect(session,candidate),candidate).supported());
    }
    @Test void rejectsDisabledActualPrimaryKey() throws Exception {
        var table = fixture.profileTable("_N",List.of("ID"),List.of(column("ID",OracleType.NUMBER,false,false)));
        var candidate = fixture.profile(List.of(table),List.of());
        hasIssue(capabilities.check(reader.inspect(session,candidate),candidate),"KEY_MISMATCH");
    }
    @Test void acceptsExplicitLogicalRelationButRequiresUniqueParent() throws Exception {
        var original=profile();
        var logical=new Relation("manual-link",original.tables().get(1).table(),List.of("ID"),
            original.tables().getFirst().table(),List.of("ID"),RelationDirection.CHILD_TO_PARENT);
        var tree=new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(fixture.profile(original.tables(),List.of(logical)));
        ((com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/relations/0")).put("kind","LOGICAL");
        var parsed=assertDoesNotThrow(()->new datatransfer.profile.ProfileLoader().parse(tree.toString()));
        hasIssue(capabilities.check(reader.inspect(session,parsed),parsed),"LOGICAL_PARENT_KEY_REQUIRED");
        var relation=(com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/relations/0");
        relation.putArray("fromColumns").add("P_TENANT").add("P_ID");
        relation.putArray("toColumns").add("TENANT_ID").add("ID");
        parsed=new datatransfer.profile.ProfileLoader().parse(tree.toString());
        assertTrue(capabilities.check(reader.inspect(session,parsed),parsed).supported());
    }
    @Test void resolvesTargetNamesAndReportsMissingSequence() throws Exception {
        var table = new TableProfile(fixture.table("_SOURCE_ONLY"),fixture.table("_N"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),
            List.of(column("ID",OracleType.NUMBER,false,false)),List.of(),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_NOSEQ")));
        var candidate = fixture.profile(List.of(table),List.of());
        var metadata = reader.inspect(session,candidate,MetadataSide.TARGET);
        assertTrue(metadata.tables().containsKey(fixture.table("_N")));
        assertFalse(metadata.tables().containsKey(fixture.table("_SOURCE_ONLY")));
        hasIssue(capabilities.check(metadata,candidate),"SEQUENCE_NOT_VISIBLE");
    }
    @Test void reportsMissingOrInaccessibleTableWithoutAssumingItExists() throws Exception {
        var table = fixture.profileTable("_MISSING",List.of("ID"),List.of(column("ID",OracleType.NUMBER,false,true)));
        var profile = fixture.profile(List.of(table),List.of());
        var snapshot = reader.inspect(session,profile);
        hasIssue(capabilities.check(snapshot,profile),"TABLE_NOT_VISIBLE");
    }
    @Test void rejectsWrongPrimaryKeyOrderAndNullableDeclaration() throws Exception {
        var original = profile();
        var parent = original.tables().getFirst();
        var wrong = new TableProfile(parent.table(),parent.target(),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID","TENANT_ID")),
            parent.columns(), parent.matchColumns(),parent.idStrategy());
        var changed = fixture.profile(List.of(wrong,original.tables().get(1)),original.relations());
        hasIssue(capabilities.check(reader.inspect(session,changed),changed),"KEY_MISMATCH");
        var columns = new ArrayList<>(parent.columns());
        columns.set(3,column("LABEL",OracleType.VARCHAR2,false,false));
        wrong = new TableProfile(parent.table(),parent.target(),parent.key(),columns,List.of(),parent.idStrategy());
        changed = fixture.profile(List.of(wrong,original.tables().get(1)),original.relations());
        hasIssue(capabilities.check(reader.inspect(session,changed),changed),"NULLABILITY_MISMATCH");
    }
    @Test void rejectsForgedRelationAndUnconstrainedMatchKey() throws Exception {
        var original = profile();
        var relation = original.relations().getFirst();
        var wrong = new Relation(relation.name(),relation.from(),relation.fromColumns(),relation.to(),List.of("ID","TENANT_ID"),relation.direction());
        var changed = fixture.profile(original.tables(), List.of(wrong));
        hasIssue(capabilities.check(reader.inspect(session,changed),changed),"RELATION_MISMATCH");
        var parent = original.tables().getFirst();
        var table = new TableProfile(parent.table(),parent.target(),parent.key(),parent.columns(),List.of("CODE"),parent.idStrategy());
        changed = fixture.profile(List.of(table,original.tables().get(1)),original.relations());
        hasIssue(capabilities.check(reader.inspect(session,changed),changed),"MATCH_KEY_NOT_UNIQUE");
    }
    @Test void targetRequiresTriggerReviewAndDetectsFunctionBasedUniqueIndex() throws Exception {
        var original = profile();
        var child = original.tables().get(1);
        var generatedChild = new TableProfile(child.table(),child.target(),child.key(),child.columns(),child.matchColumns(),new IdStrategy(IdStrategyType.IDENTITY_OR_TRIGGER,null));
        var profile = fixture.profile(List.of(original.tables().getFirst(),generatedChild),original.relations());
        var snapshot = reader.inspect(session,profile,MetadataSide.TARGET);
        hasIssue(capabilities.check(snapshot,profile),"TRIGGER_REVIEW_REQUIRED");
        var triggerHash = snapshot.tables().get(fixture.table("_C")).triggers().getFirst().bodyHash();
        assertTrue(capabilities.check(snapshot,profile,Set.of(triggerHash)).supported());
        var table = fixture.profileTable("_F",List.of("ID"),List.of(column("ID",OracleType.NUMBER,false,true),column("CODE",OracleType.VARCHAR2,true,false)));
        var indexProfile = fixture.profile(List.of(table),List.of());
        hasIssue(capabilities.check(reader.inspect(session,indexProfile,MetadataSide.TARGET),indexProfile),"FUNCTION_INDEX_UNSUPPORTED");
    }
    @Test void rejectsUnsupportedActualTypeEvenWhenProfileClaimsBlob() throws Exception {
        var table = fixture.profileTable("_X",List.of("ID"),List.of(column("ID",OracleType.NUMBER,false,true),column("BAD",OracleType.BLOB,true,false)));
        var profile = fixture.profile(List.of(table),List.of());
        hasIssue(capabilities.check(reader.inspect(session,profile),profile),"UNSUPPORTED_TYPE");
    }
    @Test void discoveryListsFixturesAndExecutesSelectOnly() throws Exception {
        var restricted = (Connection) java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args) -> {
            if (method.getName().equals("prepareStatement") && args != null && args[0] instanceof String sql) {
                assertTrue(sql.stripLeading().toUpperCase(Locale.ROOT).startsWith("SELECT"),"Metadata must use SELECT only");
            }
            if (method.getName().equals("createStatement")) fail("Unbound metadata statement is not permitted");
            try { return method.invoke(fixture.connection(),args); } catch (java.lang.reflect.InvocationTargetException error) { throw error.getCause(); }
        });
        var readSession = new OracleSession(restricted);
        assertTrue(reader.listTables(readSession,fixture.owner).contains(fixture.table("_P")));
        assertFalse(reader.inspect(readSession,profile()).tables().isEmpty());
    }
}
