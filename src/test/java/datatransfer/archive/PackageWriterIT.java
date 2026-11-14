package datatransfer.archive;

import datatransfer.codec.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.selection.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.io.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Gerçek Oracle seçimini çok parçalı LOB ve maskeli kayıtlarla şifreli paket dosyasına çıkarır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PackageWriterIT {
    @TempDir static Path directory;
    private OracleTestFixture fixture;
    private ArchiveTestKeys keys;
    private final byte[] binary=new byte[10000];
    private final String text="Çağrı 😀".repeat(1000);
    @BeforeAll void setup()throws Exception {
        keys=new ArchiveTestKeys();new Random(17).nextBytes(binary);fixture=new OracleTestFixture();fixture.createTable("_EXP","ID NUMBER PRIMARY KEY,TEXT VARCHAR2(4000 CHAR),B BLOB,C CLOB");
        try(var insert=fixture.connection().prepareStatement("INSERT INTO "+q()+" VALUES(?,?,?,?)")) {
            insert.setInt(1,1);insert.setString(2,"source-secret-marker");insert.setBinaryStream(3,new ByteArrayInputStream(binary));insert.setCharacterStream(4,new StringReader(text));assertEquals(1,insert.executeUpdate());
        }
        fixture.connection().commit();fixture.awaitFlashbackReady("_EXP");
    }
    @AfterAll void cleanup()throws Exception{if(fixture!=null)fixture.close();}
    @Test void exportsMaskedNdjsonAndSplitsLobsWithSignedEncryptedManifest()throws Exception {
        Path output=directory.resolve("export.odtp");PackageDescriptor descriptor;
        try(var selection=select(true)){descriptor=new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),output);}
        assertEquals(1,descriptor.rowCount());assertEquals(Files.size(output),descriptor.fileBytes());
        assertEquals(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(output))),descriptor.sha256());
        try(var archive=FramedArchive.open(output)) {
            var crypto=new JoseCodec();String signed=new String(crypto.decrypt(new String(archive.readManifest(),StandardCharsets.US_ASCII),new CryptoContext(archive.packageId(),-1,"MANIFEST"),keys,12*1024*1024),StandardCharsets.US_ASCII);
            var manifest=new ManifestCodec().decode(crypto.verify(signed,archive.packageId(),keys));
            assertEquals(descriptor.packageId(),manifest.packageId());assertEquals(descriptor.payloadBytes(),manifest.payloadBytes());assertEquals(manifest.chunks().size(),archive.chunkCount());assertTrue(archive.chunkCount()>5);
            var lobs=new HashMap<String,ByteArrayOutputStream>();var rows=new ArrayList<RowEnvelope>();
            for(var chunk:manifest.chunks()) {
                byte[] plain=crypto.decrypt(new String(archive.readChunk(chunk.sequence()),StandardCharsets.US_ASCII),new CryptoContext(manifest.packageId(),chunk.sequence(),chunk.kind()),keys,2048);
                assertEquals(chunk.plainBytes(),plain.length);
                if(chunk.kind().equals("LOB"))lobs.computeIfAbsent(chunk.contentId(),id->new ByteArrayOutputStream()).write(plain);
                else {var input=new ByteArrayInputStream(plain);Optional<RowEnvelope> row;while((row=new RowJsonCodec().readNext(input,2048)).isPresent())rows.add(row.get());}
            }
            assertEquals(1,rows.size());assertEquals("hidden",rows.getFirst().values().get("TEXT").value());
            assertArrayEquals(binary,lobs.get(rows.getFirst().values().get("B").lob().id()).toByteArray());
            assertEquals(text,lobs.get(rows.getFirst().values().get("C").lob().id()).toString(StandardCharsets.UTF_8));
        }
        try(var verified=new PackageVerifier().verify(output,keys)) {
            var row=verified.readRow(verified.rowIds().iterator().next());
            try(var input=verified.open(row.values().get("B").lob())){assertArrayEquals(binary,input.readAllBytes());}
            try(var input=verified.open(row.values().get("C").lob())){assertEquals(text,new String(input.readAllBytes(),StandardCharsets.UTF_8));}
        }
    }
    @Test void neverOverwritesOutputOrPublishesFailedSelection()throws Exception {
        Path existing=directory.resolve("existing.odtp");Files.writeString(existing,"keep");
        try(var selection=select(true)){assertThrows(IOException.class,()->new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),existing));}
        assertEquals("keep",Files.readString(existing));
        fixture.execute("UPDATE "+q()+" SET TEXT=RPAD('x',3000,'x') WHERE ID=1");fixture.connection().commit();
        try(var selection=select(false)) {
            Path failed=directory.resolve("failed.odtp");assertThrows(java.sql.SQLException.class,()->new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),failed));assertFalse(Files.exists(failed));
        } finally{fixture.execute("UPDATE "+q()+" SET TEXT='source-secret-marker' WHERE ID=1");fixture.connection().commit();}
        try(var files=Files.list(directory)){assertFalse(files.anyMatch(path->path.getFileName().toString().endsWith(".partial")));}
    }
    @Test void rejectsSharedRecipientAndSigningKeyBeforeWriting()throws Exception {
        Path output=directory.resolve("same-key.odtp");
        try(var selection=select(true)){assertThrows(IllegalArgumentException.class,()->new PackageWriter().write(selection,keys.recipient("recipient"),new SigningKey("sender",keys.recipientPrivate("recipient")),output));}
        assertFalse(Files.exists(output));
    }
    @Test void preservesNullAndEmptyLobsAcrossFullExportAndVerification()throws Exception {
        fixture.execute("INSERT INTO "+q()+" (ID,B,C) VALUES(2,EMPTY_BLOB(),EMPTY_CLOB())");fixture.execute("INSERT INTO "+q()+" (ID) VALUES(3)");fixture.connection().commit();
        Path output=directory.resolve("empty-null.odtp");
        try {
            try(var selection=select(true,true)){new PackageWriter().write(selection,keys.recipient("recipient"),keys.signing("sender"),output);}
            try(var verified=new PackageVerifier().verify(output,keys)) {
                assertEquals(3,verified.rowIds().size());
                for(var id:verified.rowIds()) {
                    var row=verified.readRow(id);String value=row.values().get("ID").value();
                    if(value.equals("2"))for(String name:List.of("B","C")){var ref=row.values().get(name).lob();assertNotNull(ref);assertEquals(0,ref.byteLength());try(var input=verified.open(ref)){assertEquals(-1,input.read());}}
                    if(value.equals("3"))for(String name:List.of("B","C")){assertNull(row.values().get(name).lob());assertNull(row.values().get(name).value());}
                }
            }
        } finally{fixture.execute("DELETE FROM "+q()+" WHERE ID IN (2,3)");fixture.connection().commit();}
    }
    private SelectionResult select(boolean mask)throws Exception {return select(mask,false);}
    private SelectionResult select(boolean mask,boolean all)throws Exception {
        var table=fixture.profileTable("_EXP",List.of("ID"),List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,true),
            new ColumnRule("TEXT",OracleType.VARCHAR2,true,true,mask,false,mask?new OracleValue(OracleType.VARCHAR2,"hidden"):null),new ColumnRule("B",OracleType.BLOB,true,true,false,false),new ColumnRule("C",OracleType.CLOB,true,true,false,false)));
        var profile=new Profile(1,"export-test",List.of(table),List.of(new RootSelection(table.table(),List.of(new FilterPredicate("ID",all?FilterOperator.GT:FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,all?"0":"1")))),List.of())),List.of(),new TransferLimits(10,65536,2048,16384,2048));
        var session=new OracleSession(fixture.connection());return new SelectionPlanner().select(session,profile,new OracleMetadataReader().inspect(session,profile));
    }
    private String q(){return fixture.qualified(fixture.table("_EXP"));}
}
