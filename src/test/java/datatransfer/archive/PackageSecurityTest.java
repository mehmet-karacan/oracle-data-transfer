package datatransfer.archive;

import datatransfer.codec.*;
import datatransfer.model.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Gerçek şifreli dosyalarda eksik, karışmış, bozulmuş ve imzalı olsa da tutarsız payload'ların reddini sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PackageSecurityTest {
    @TempDir static Path directory;
    private ArchiveTestKeys keys;
    @BeforeAll void setup()throws Exception{keys=new ArchiveTestKeys();}
    private RowEnvelope row(PackageManifest base,String number){return new RowEnvelope(1,new SourceRowId(SourceDatabaseIdentity.from(base.source()),base.tables().getFirst().table(),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,number)))),Map.of("ID",new EncodedValue(OracleType.NUMBER,number,null)));}
    private Path write(String variant)throws Exception {
        var base=ManifestCodecTest.sample();var crypto=new JoseCodec();byte[] plain=new RowJsonCodec().encode(row(base,"1"),2048);
        if(variant.equals("wrong-column"))plain=new String(plain,StandardCharsets.UTF_8).replace("\"ID\":{","\"EXTRA\":{").getBytes(StandardCharsets.UTF_8);
        if(variant.equals("duplicate-row")){var duplicate=new ByteArrayOutputStream();duplicate.write(plain);duplicate.write(plain);plain=duplicate.toByteArray();}
        if(variant.equals("wrong-source"))plain=new String(plain,StandardCharsets.UTF_8).replace("\"databaseName\":\"DB\"","\"databaseName\":\"OTHER\"").getBytes(StandardCharsets.UTF_8);
        UUID chunkId=variant.equals("mixed-package")?UUID.randomUUID():base.packageId();
        byte[] cipher=crypto.encrypt(plain,new CryptoContext(chunkId,0,"ROWS"),keys.recipient("recipient"),4096).getBytes(StandardCharsets.US_ASCII);
        var descriptor=new ChunkDescriptor(0,"ROWS","rows",0,plain.length,PackageDigests.sha256(cipher));
        if(variant.equals("bad-hash"))descriptor=new ChunkDescriptor(0,"ROWS","rows",0,plain.length,"0".repeat(64));
        long count=variant.equals("duplicate-row")?2:1;
        var manifest=new PackageManifest(1,base.packageId(),base.profile(),base.source(),base.sourceScn(),base.tables(),base.sequences(),List.of(descriptor),List.of(new TableCount(base.tables().getFirst().table(),count)),count,plain.length);
        byte[] manifestBytes=new ManifestCodec().encode(manifest);
        if(variant.equals("path-content"))manifestBytes=new String(manifestBytes,StandardCharsets.UTF_8).replace("\"contentId\":\"rows\"","\"contentId\":\"../outside\"").getBytes(StandardCharsets.UTF_8);
        if(variant.equals("wrong-count"))manifestBytes=new String(manifestBytes,StandardCharsets.UTF_8).replace("\"rowCount\":1","\"rowCount\":2").replace("\"rows\":1","\"rows\":2").getBytes(StandardCharsets.UTF_8);
        String signed=crypto.sign(manifestBytes,base.packageId(),keys.signing("sender"));byte[] encryptedManifest=crypto.encrypt(signed.getBytes(StandardCharsets.US_ASCII),new CryptoContext(base.packageId(),-1,"MANIFEST"),keys.recipient("recipient"),12*1024*1024).getBytes(StandardCharsets.US_ASCII);
        Path path=directory.resolve(UUID.randomUUID()+".odtp");
        try(var writer=FramedArchive.create(path,base.packageId())){if(!variant.equals("missing"))writer.chunk(cipher);if(variant.equals("extra"))writer.chunk(cipher);writer.finish(encryptedManifest);}return path;
    }
    @Test void verifiesBeforeExposingRowsAndSupportsIndexedReads()throws Exception {
        Path path=write("valid");
        try(var verified=new PackageVerifier().verify(path,keys)) {
            assertEquals(1,verified.rowIds().size());assertEquals(PackageDigests.sha256(path),verified.sha256());verified.verifyUnchanged();
            var row=verified.readRow(verified.rowIds().iterator().next());assertEquals("1",row.values().get("ID").value());var rows=new ArrayList<RowEnvelope>();verified.forEachRow(rows::add);assertEquals(List.of(row),rows);
        }
    }
    @Test void rejectsMissingExtraMixedTamperedAndStructurallyWrongPackages()throws Exception {
        for(String variant:List.of("missing","extra","mixed-package","bad-hash","wrong-column","duplicate-row","wrong-source","path-content","wrong-count")) {
            Path path=write(variant);assertThrows(IOException.class,()->new PackageVerifier().verify(path,keys),variant);
        }
        Path truncated=write("valid");byte[] bytes=Files.readAllBytes(truncated);Files.write(truncated,Arrays.copyOf(bytes,bytes.length-1));assertThrows(IOException.class,()->new PackageVerifier().verify(truncated,keys));
    }
    @Test void rejectsWrongRecipientAndUnknownSigner()throws Exception {
        Path path=write("valid");var other=new ArchiveTestKeys();assertThrows(IOException.class,()->new PackageVerifier().verify(path,other));
        KeyProvider noSigner=new KeyProvider(){
            public RecipientKey recipient(String id)throws java.security.GeneralSecurityException{return keys.recipient(id);}
            public SigningKey signing(String id)throws java.security.GeneralSecurityException{return keys.signing(id);}
            public java.security.interfaces.RSAPrivateKey recipientPrivate(String id)throws java.security.GeneralSecurityException{return keys.recipientPrivate(id);}
            public java.security.interfaces.RSAPublicKey trustedSigner(String id)throws java.security.GeneralSecurityException{throw new java.security.GeneralSecurityException();}
        };
        assertThrows(IOException.class,()->new PackageVerifier().verify(path,noSigner));
    }
    @Test void rejectsPostVerificationCipherChangeEvenWhenTimestampIsRestored()throws Exception {
        Path path=write("valid");var time=Files.getLastModifiedTime(path);
        try(var verified=new PackageVerifier().verify(path,keys)) {
            var id=verified.rowIds().iterator().next();byte[] bytes=Files.readAllBytes(path);int size=ByteBuffer.wrap(bytes).getInt(24);int position=28+size-10;bytes[position]=bytes[position]=='A'?(byte)'B':(byte)'A';Files.write(path,bytes);Files.setLastModifiedTime(path,time);
            assertThrows(IOException.class,()->verified.readRow(id));
        }
        Path closed=write("valid");var verified=new PackageVerifier().verify(closed,keys);var id=verified.rowIds().iterator().next();verified.close();assertThrows(IOException.class,()->verified.readRow(id));
    }
    @Test void validatesAllLobContentBeforeExposingPackageAndPreservesEmptyLob()throws Exception {
        for(String variant:List.of("bad-hash","wrong-character-count","invalid-utf8","orphan","missing","unmasked")) {
            Path path=writeLob(variant);assertThrows(IOException.class,()->new PackageVerifier().verify(path,keys),variant);
        }
        for(String variant:List.of("valid","empty")) {
            Path path=writeLob(variant);var verified=new PackageVerifier().verify(path,keys);var row=verified.readRow(verified.rowIds().iterator().next());var reference=row.values().get("C").lob();
            try(var input=verified.open(reference)){assertEquals(variant.equals("empty")?"":"ş😀a",new String(input.readAllBytes(),StandardCharsets.UTF_8));}
            var wrong=new LobReference(reference.id(),reference.byteLength()+1,reference.characterLength(),reference.sha256());assertThrows(IOException.class,()->verified.open(wrong));
            var input=verified.open(reference);verified.close();assertThrows(IOException.class,input::read);input.close();
        }
    }
    private Path writeLob(String variant)throws Exception {
        var base=ManifestCodecTest.sample();var definition=base.profile().tables().getFirst();var columns=new ArrayList<>(definition.columns());columns.add(new ColumnRule("C",OracleType.CLOB,true,true,variant.equals("unmasked"),false));
        var profile=new Profile(1,"lob-test",List.of(new TableProfile(definition.table(),definition.target(),definition.key(),columns,definition.matchColumns(),definition.idStrategy())),base.profile().roots(),List.of(),base.profile().limits());
        var table=base.tables().getFirst();var actual=new LinkedHashMap<>(table.columns());actual.put("C",new ColumnMetadata("C","CLOB",null,4000,null,null,0,null,true,2,false,false,false,null,null,false,null,null));
        var metadata=new TableMetadata(table.table(),false,actual,table.constraints(),table.indexes(),table.triggers(),true,true,Set.of(),Set.of("SELECT"));
        byte[] content=(variant.equals("empty")?"":"ş😀a").getBytes(StandardCharsets.UTF_8);if(variant.equals("invalid-utf8"))content=new byte[]{(byte)255};
        long chars=variant.equals("empty")?0:4;if(variant.equals("wrong-character-count"))chars++;
        var reference=new LobReference(variant.equals("missing")?"missing":"lob-1",content.length,chars,variant.equals("bad-hash")?"0".repeat(64):PackageDigests.sha256(content));
        var original=row(base,"1");var values=new LinkedHashMap<>(original.values());values.put("C",new EncodedValue(OracleType.CLOB,null,null,variant.equals("orphan")?null:reference));
        byte[] rowBytes=new RowJsonCodec().encode(new RowEnvelope(1,original.id(),values),4096);
        var chunks=new ArrayList<ChunkDescriptor>();var ciphers=new ArrayList<byte[]>();var plains=new ArrayList<byte[]>();
        if(content.length>1){plains.add(Arrays.copyOf(content,1));plains.add(Arrays.copyOfRange(content,1,content.length));}else plains.add(content);
        plains.add(rowBytes);var crypto=new JoseCodec();long total=0;
        for(int i=0;i<plains.size();i++) {
            boolean rows=i==plains.size()-1;String kind=rows?"ROWS":"LOB";byte[] plain=plains.get(i);total+=plain.length;
            byte[] cipher=crypto.encrypt(plain,new CryptoContext(base.packageId(),i,kind),keys.recipient("recipient"),4096).getBytes(StandardCharsets.US_ASCII);ciphers.add(cipher);
            chunks.add(new ChunkDescriptor(i,kind,rows?"rows":"lob-1",rows?0:i,plain.length,PackageDigests.sha256(cipher)));
        }
        var manifest=new PackageManifest(1,base.packageId(),profile,base.source(),base.sourceScn(),List.of(metadata),List.of(),chunks,base.tableCounts(),1,total);
        String signed=crypto.sign(new ManifestCodec().encode(manifest),base.packageId(),keys.signing("sender"));byte[] encrypted=crypto.encrypt(signed.getBytes(StandardCharsets.US_ASCII),new CryptoContext(base.packageId(),-1,"MANIFEST"),keys.recipient("recipient"),12*1024*1024).getBytes(StandardCharsets.US_ASCII);
        Path path=directory.resolve(UUID.randomUUID()+".odtp");try(var writer=FramedArchive.create(path,base.packageId())){for(byte[] cipher:ciphers)writer.chunk(cipher);writer.finish(encrypted);}return path;
    }
    @Test void invalidatesEveryReaderAfterObservedFileChange()throws Exception {
        Path path=write("valid");try(var verified=new PackageVerifier().verify(path,keys)) {
            var id=verified.rowIds().iterator().next();Files.setLastModifiedTime(path,java.nio.file.attribute.FileTime.fromMillis(Files.getLastModifiedTime(path).toMillis()+2000));
            assertThrows(IOException.class,()->verified.readRow(id));assertThrows(IllegalStateException.class,verified::rowIds);
        }
    }
    @Test void rejectsDuplicateCipherFrameEvenWhenContainerCountIsUnchanged()throws Exception {
        Path source=writeLob("valid"),duplicate=directory.resolve("duplicate-frame.odtp");
        try(var archive=FramedArchive.open(source);var writer=FramedArchive.create(duplicate,archive.packageId())) {
            assertEquals(3,archive.chunkCount());writer.chunk(archive.readChunk(0));writer.chunk(archive.readChunk(0));writer.chunk(archive.readChunk(2));writer.finish(archive.readManifest());
        }
        assertThrows(IOException.class,()->new PackageVerifier().verify(duplicate,keys));
    }
}
