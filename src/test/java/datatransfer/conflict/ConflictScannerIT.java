package datatransfer.conflict;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.archive.*;
import datatransfer.selection.SelectionPlanner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer paketini gerçek hedefle karşılaştırır ve önizlemenin veri yazmadan bağlandığını doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConflictScannerIT {
    @TempDir static Path directory;
    private OracleTestFixture fixture;
    private ArchiveTestKeys keys;
    private Profile profile;
    private Path archive;
    private OracleSession session;
    @BeforeAll void setup()throws Exception {
        fixture=new OracleTestFixture();keys=new ArchiveTestKeys();session=new OracleSession(fixture.connection());
        String ddl="ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,TEXT VARCHAR2(40 CHAR),B BLOB,C CLOB";
        fixture.createTable("_CS",ddl);fixture.createTable("_CT",ddl);fixture.createSequence("_SEQ");
        fixture.execute("INSERT INTO "+q("_CS")+" VALUES(1,'same-business','source-private-value',HEXTORAW('010203'),TO_CLOB('same clob'))");
        fixture.execute("INSERT INTO "+q("_CS")+" VALUES(2,'new-business','source-private-value',NULL,EMPTY_CLOB())");
        fixture.execute("INSERT INTO "+q("_CT")+" VALUES(9,'same-business','hidden',HEXTORAW('010204'),TO_CLOB('same clob'))");
        fixture.connection().commit();fixture.awaitFlashbackReady("_CS");fixture.awaitFlashbackReady("_CT");
        var source=fixture.profileTable("_CS",List.of("ID"),List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,false),new ColumnRule("CODE",OracleType.VARCHAR2,false,true,false,false),
            new ColumnRule("TEXT",OracleType.VARCHAR2,true,true,true,false,new OracleValue(OracleType.VARCHAR2,"hidden")),
            new ColumnRule("B",OracleType.BLOB,true,true,false,false),new ColumnRule("C",OracleType.CLOB,true,true,false,false)));
        var table=new TableProfile(source.table(),fixture.table("_CT"),source.key(),source.columns(),List.of("CODE"),new IdStrategy(IdStrategyType.SEQUENCE,fixture.table("_SEQ")));
        profile=new Profile(1,"conflict-test",List.of(table),List.of(new RootSelection(source.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.of())),List.of(),TransferLimits.defaults());
        archive=directory.resolve("source.odtp");
        try(var selection=new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile))){new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),archive);}
    }
    @AfterAll void cleanup()throws Exception {if(fixture!=null)fixture.close();}
    @Test void previewUsesMaskedPayloadAndComparesLobContentWithoutReferenceIds()throws Exception {
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=new ConflictScanner().preview(session,verified,profile,metadata());
            var matched=preview.rows().values().stream().filter(r->r.match().status()==MatchResolution.Status.VERIFIED).findFirst().orElseThrow();
            assertEquals(Set.of("ID","B"),matched.differences().stream().map(ColumnDiff::column).collect(java.util.stream.Collectors.toSet()));
            assertEquals(2,preview.rows().size());assertEquals(1,preview.rows().values().stream().filter(r->r.match().status()==MatchResolution.Status.NONE).count());
            assertEquals(verified.sha256(),preview.packageHash());assertEquals(metadata().identity(),preview.target().identity());
            assertTrue(preview.targetScn()>0);assertTrue(preview.profileHash().matches("[0-9a-f]{64}"));assertTrue(preview.metadataHash().matches("[0-9a-f]{64}"));
            assertFalse(preview.toString().contains("same-business"));assertFalse(matched.toString().contains("hidden"));
            for(var difference:matched.differences())assertFalse(difference.toString().contains("same-business"));
        }
    }
    @Test void previewExecutesOnlySelectAndDoesNotAllocateSequenceValues()throws Exception {
        long before=nextSequenceValue();var statements=new ArrayList<String>();
        var guarded=(Connection)java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args)->{
            if(method.getName().equals("prepareStatement")) {
                String sql=((String)args[0]).stripLeading().toUpperCase(Locale.ROOT);statements.add(sql);
                assertTrue(sql.startsWith("SELECT"));assertFalse(sql.contains("NEXTVAL"));assertFalse(sql.contains("FOR UPDATE"));
            }
            assertFalse(Set.of("createStatement","prepareCall","commit","rollback","setAutoCommit").contains(method.getName()));
            try {
                var result=method.invoke(fixture.connection(),args);
                if(result instanceof PreparedStatement statement)return java.lang.reflect.Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),new Class<?>[]{PreparedStatement.class},(wrapped,operation,arguments)->{
                    if(operation.getName().equals("getConnection"))return proxy;
                    try{return operation.invoke(statement,arguments);}catch(java.lang.reflect.InvocationTargetException e){throw e.getCause();}
                });
                return result;
            } catch(java.lang.reflect.InvocationTargetException e){throw e.getCause();}
        });
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            assertEquals(2,new ConflictScanner().preview(new OracleSession(guarded),verified,profile,metadata()).rows().size());
        }
        assertTrue(statements.stream().anyMatch(sql->sql.contains("AS OF SCN")));assertEquals(before,nextSequenceValue());
    }
    @Test void changedTargetIdentityOrSchemaCannotUseOldMetadata()throws Exception {
        var original=metadata();var identity=original.identity();
        var wrong=new TargetIdentity("WRONG",identity.dbName(),identity.containerName(),identity.serviceName(),identity.sessionUser(),identity.currentSchema(),identity.databaseMajorVersion(),identity.databaseVersion(),identity.driverVersion());
        var stale=new MetadataSnapshot(wrong,original.side(),original.tables(),original.sequences(),original.issues(),original.inspectedAt());
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            assertThrows(IllegalArgumentException.class,()->new ConflictScanner().preview(session,verified,profile,stale));
            fixture.execute("ALTER TABLE "+q("_CT")+" ADD EXTRA NUMBER");
            try{assertThrows(IllegalArgumentException.class,()->new ConflictScanner().preview(session,verified,profile,original));}
            finally{fixture.execute("ALTER TABLE "+q("_CT")+" DROP COLUMN EXTRA");fixture.awaitFlashbackReady("_CT");}
        }
    }
    @Test void differentProfileOrChangedPackageIsRejectedBeforeQueries()throws Exception {
        var changed=new Profile(1,"different",profile.tables(),profile.roots(),profile.relations(),profile.limits());
        var noSql=(Connection)java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args)->{throw new AssertionError("Rejected input queried Oracle");});
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            assertThrows(IllegalArgumentException.class,()->new ConflictScanner().preview(new OracleSession(noSql),verified,changed,metadata()));
        }
        Path modified=directory.resolve("modified.odtp");Files.copy(archive,modified);
        try(var verified=new PackageVerifier().verify(modified,keys)) {
            byte[] bytes=Files.readAllBytes(modified);bytes[70]^=1;Files.write(modified,bytes);
            assertThrows(java.io.IOException.class,()->new ConflictScanner().preview(new OracleSession(noSql),verified,profile,metadata()));
        }
    }
    private MetadataSnapshot metadata()throws Exception{return new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET);}
    @Test void totalTargetPreimagesCannotExceedThePreviewBudget()throws Exception {
        var bounded=new Profile(1,profile.name(),profile.tables(),profile.roots(),profile.relations(),new TransferLimits(10,4096,4096,1024,4096));
        Path limited=directory.resolve("bounded.odtp");
        try(var selection=new SelectionPlanner().select(session,bounded,new OracleMetadataReader().inspect(session,bounded))){new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),limited);}
        fixture.execute("ALTER TABLE "+q("_CT")+" MODIFY TEXT VARCHAR2(4000 CHAR)");
        try {
            fixture.execute("UPDATE "+q("_CT")+" SET TEXT=RPAD('x',2400,'x') WHERE ID=9");
            fixture.execute("INSERT INTO "+q("_CT")+" (ID,CODE,TEXT) VALUES(99,'new-business',RPAD('y',2400,'y'))");
            fixture.connection().commit();fixture.awaitFlashbackReady("_CT");
            try(var verified=new PackageVerifier().verify(limited,keys)) {
                assertThrows(java.io.IOException.class,()->new ConflictScanner().preview(session,verified,bounded,new OracleMetadataReader().inspect(session,bounded,MetadataSide.TARGET)));
            }
        } finally {
            fixture.execute("DELETE FROM "+q("_CT")+" WHERE ID=99");fixture.execute("UPDATE "+q("_CT")+" SET TEXT='hidden' WHERE ID=9");fixture.connection().commit();
            fixture.execute("ALTER TABLE "+q("_CT")+" MODIFY TEXT VARCHAR2(40 CHAR)");fixture.awaitFlashbackReady("_CT");
        }
    }
    @Test void twoSourceRowsCannotMergeIntoTheSameTarget()throws Exception {
        fixture.createTable("_CS2","ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR) NOT NULL UNIQUE,TEXT VARCHAR2(40 CHAR),B BLOB,C CLOB");
        fixture.execute("INSERT INTO "+q("_CS2")+" (ID,CODE) VALUES(3,'same-business')");fixture.connection().commit();fixture.awaitFlashbackReady("_CS2");
        var first=profile.tables().getFirst();var second=new TableProfile(fixture.table("_CS2"),first.target(),first.key(),first.columns(),first.matchColumns(),first.idStrategy());
        var roots=new ArrayList<>(profile.roots());roots.add(new RootSelection(second.table(),List.of(new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"3")))),List.of()));
        var multiple=new Profile(1,"multiple-source",List.of(first,second),roots,List.of(),TransferLimits.defaults());
        Path path=directory.resolve("multiple.odtp");
        try(var selected=new SelectionPlanner().select(session,multiple,new OracleMetadataReader().inspect(session,multiple))){new PackageWriter().write(selected,keys.recipient("recipient"),keys.signing("sender"),path);}
        try(var verified=new PackageVerifier().verify(path,keys)) {
            var preview=new ConflictScanner().preview(session,verified,multiple,new OracleMetadataReader().inspect(session,multiple,MetadataSide.TARGET));
            assertEquals(3,preview.rows().size());
            assertEquals(2,preview.rows().values().stream().filter(r->r.match().status()==MatchResolution.Status.AMBIGUOUS&&r.match().reason()==MatchResolution.Reason.SHARED_TARGET).count());
            assertEquals(1,preview.rows().values().stream().filter(r->r.match().status()==MatchResolution.Status.NONE).count());
        }
    }
    @Test void targetConversionRejectsTheMaskedValueIfItNoLongerFits()throws Exception {
        fixture.execute("UPDATE "+q("_CT")+" SET TEXT='x' WHERE ID=9");fixture.connection().commit();
        fixture.execute("ALTER TABLE "+q("_CT")+" MODIFY TEXT VARCHAR2(4 CHAR)");fixture.awaitFlashbackReady("_CT");
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            assertThrows(IllegalArgumentException.class,()->new ConflictScanner().preview(session,verified,profile,metadata()));
        } finally {
            fixture.execute("ALTER TABLE "+q("_CT")+" MODIFY TEXT VARCHAR2(40 CHAR)");fixture.execute("UPDATE "+q("_CT")+" SET TEXT='hidden' WHERE ID=9");
            fixture.connection().commit();fixture.awaitFlashbackReady("_CT");
        }
    }
    @Test void includesIncomingReferencesFromTablesOutsideTheProfile()throws Exception {
        fixture.createTable("_EXT_REF","ID NUMBER PRIMARY KEY,CODE VARCHAR2(30 CHAR),FOREIGN KEY(CODE) REFERENCES "+q("_CT")+"(CODE)");
        try(var verified=new PackageVerifier().verify(archive,keys)) {
            var preview=new ConflictScanner().preview(session,verified,profile,metadata());
            var incoming=preview.references().incoming().get(fixture.table("_CT"));
            assertTrue(incoming.stream().anyMatch(r->r.childTable().equals(fixture.table("_EXT_REF"))&&r.parentColumns().equals(List.of("CODE"))));
        }
    }
    private String q(String suffix){return fixture.qualified(fixture.table(suffix));}
    private long nextSequenceValue()throws Exception {
        try(var statement=fixture.connection().prepareStatement("SELECT LAST_NUMBER FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER=? AND SEQUENCE_NAME=?")) {
            statement.setString(1,fixture.owner);statement.setString(2,fixture.table("_SEQ").name());try(var rows=statement.executeQuery()){assertTrue(rows.next());return rows.getLong(1);}
        }
    }
}
