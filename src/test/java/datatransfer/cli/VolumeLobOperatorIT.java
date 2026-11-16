package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.model.*;
import datatransfer.oracle.OracleTestFixture;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer için gerçek 64 MiB BLOB güncellemesini 512 MiB heap sınırında uçtan uca sınar.
 * Tam içeriği belleğe toplamaz. Paket, hedef ve sınır aşımı davranışını bağımsız SHA-256 sabitleriyle doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class VolumeLobOperatorIT {
    private static final long BYTES=67_108_864L;
    private static final String SOURCE_HASH="50e82e3da6c149bb398607686651747079c8b5bfaa5d94da726ed67a306d60f8";
    private static final String ORIGINAL_HASH="4837a95dd81ba9538d985c345eb4fbcde7922e7ce3eb1727470cf2687687155e";
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();

    @Test void updatesExact64MibBlobAndRejectsOneByteOverflowWithoutPublishingAPackage()throws Exception {
        exercise("SECUREFILE");
    }
    @Test void updatesExact64MibBasicFileBlobAndRejectsOneByteOverflowWithoutPublishingAPackage()throws Exception {
        exercise("BASICFILE");
    }
    private void exercise(String storage)throws Exception {
        assertTrue(Runtime.getRuntime().maxMemory()<=536_870_912L,"Hacim kabulü -Pvolume-it ile 512 MiB heap sınırında çalışmalıdır.");
        try(var measured=new VolumeMeasurements("blob-64m-update-"+storage.toLowerCase(Locale.ROOT));var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            measured.report.put("lobBytes",BYTES);measured.report.put("storage",storage);
            fixture.createTable("_VS","ID NUMBER PRIMARY KEY,PAYLOAD BLOB");fixture.createTableWithImmediateSegments("_VT","ID NUMBER PRIMARY KEY,PAYLOAD BLOB");
            for(String suffix:List.of("_VS","_VT")) {
                if(storage.equals("BASICFILE"))fixture.execute("ALTER TABLE "+fixture.qualified(fixture.table(suffix))+" MOVE LOB(PAYLOAD) STORE AS BASICFILE (PCTVERSION 10)");
                try(var query=fixture.connection().prepareStatement("SELECT SECUREFILE FROM USER_LOBS WHERE TABLE_NAME=? AND COLUMN_NAME='PAYLOAD'")) {
                    query.setString(1,fixture.table(suffix).name());try(var rows=query.executeQuery()){assertTrue(rows.next());assertEquals(storage.equals("SECUREFILE")?"YES":"NO",rows.getString(1));assertFalse(rows.next());}
                }
            }
            long started=measured.start("fixture");insert(fixture,"_VS",7);insert(fixture,"_VT",11);fixture.connection().commit();
            fixture.awaitFlashbackReady("_VS");fixture.awaitFlashbackReady("_VT");measured.end("fixture",started);
            assertEquals(SOURCE_HASH,digest(fixture,"_VS",BYTES));assertEquals(ORIGINAL_HASH,digest(fixture,"_VT",BYTES));
            var table=new TableProfile(fixture.table("_VS"),fixture.table("_VT"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),
                List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,true),new ColumnRule("PAYLOAD",OracleType.BLOB,true,true,false,false)),List.of("ID"),new IdStrategy(IdStrategyType.PRESERVE,null));
            var profile=fixture.profile(List.of(table),List.of());Path selection=directory.resolve("profile.json"),archive=directory.resolve("package.odt"),preview=directory.resolve("preview.odt"),choices=directory.resolve("choices.ndjson"),plan=directory.resolve("plan.odt");json.writeValue(selection.toFile(),profile);
            started=measured.start("export");var exported=operator.run(true,"export","--config",operator.config.toString(),"--profile",selection.toString(),"--output",archive.toString());measured.end("export",started);assertEquals(0,exported.code(),exported.error());
            assertEquals(1,json.readTree(exported.output()).path("rowCount").asInt());assertTrue(json.readTree(exported.output()).path("payloadBytes").asLong()>=BYTES);assertTrue(Files.size(archive)>0);measured.report.put("archiveBytes",Files.size(archive));
            started=measured.start("verify");var verified=operator.run(false,"verify","--config",operator.config.toString(),"--package",archive.toString());measured.end("verify",started);assertEquals(0,verified.code(),verified.error());
            assertTrue(json.readTree(verified.output()).path("payloadBytes").asLong()>=BYTES);
            started=measured.start("preview");var scanned=operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString());measured.end("preview",started);assertEquals(0,scanned.code(),scanned.error());
            var report=operator.run(false,"report","--config",operator.config.toString(),"--preview",preview.toString());assertEquals(0,report.code(),report.error());
            assertTrue(json.readTree(report.output()).path("rows").get(0).path("candidates").get(0).path("changedColumns").toString().contains("PAYLOAD"));
            Files.writeString(choices,json.writeValueAsString(Map.of("formatVersion",1,"previewHash",json.readTree(scanned.output()).path("previewHash").asText(),"revision",1))+"\n"
                +"{\"rowNumber\":1,\"action\":\"UPDATE\",\"candidateNumber\":1,\"updateColumns\":[\"PAYLOAD\"],\"nullOverwriteColumns\":[]}\n");
            started=measured.start("decide");var decided=operator.run(false,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--choices",choices.toString(),"--output",plan.toString());measured.end("decide",started);assertEquals(0,decided.code(),decided.error());
            started=measured.start("apply");var applied=operator.run(true,"apply","--config",operator.config.toString(),"--package",archive.toString(),"--plan",plan.toString(),"--confirm-plan",json.readTree(decided.output()).path("planHash").asText());measured.end("apply",started);
            if(applied.code()!=0) {
                if(!applied.output().isBlank()){var failure=json.readTree(applied.output());measured.report.put("applyOutcome",failure.path("outcome").asText());measured.report.put("failureCode",failure.path("failureCode").asText());}
                assertEquals(ORIGINAL_HASH,digest(fixture,"_VT",BYTES));measured.report.put("rollbackReadbackVerified",true);
            }
            assertEquals(0,applied.code(),applied.error()+applied.output());
            var result=json.readTree(applied.output());assertEquals("COMMITTED",result.path("outcome").asText());assertTrue(result.path("journalRecorded").asBoolean());
            started=measured.start("independentReadback");assertEquals(SOURCE_HASH,digest(fixture,"_VS",BYTES));assertEquals(SOURCE_HASH,digest(fixture,"_VT",BYTES));measured.end("independentReadback",started);
            Path journal=operator.workspace.resolve("runs").resolve(result.path("runId").asText()).resolve("journal.odtj");
            var journalReport=operator.run(false,"report","--config",operator.config.toString(),"--journal",journal.toString());assertEquals(0,journalReport.code(),journalReport.error());assertEquals("COMMITTED",json.readTree(journalReport.output()).path("state").asText());
            started=measured.start("reconcile");var reconciled=operator.run(true,"reconcile","--config",operator.config.toString(),"--journal",journal.toString());measured.end("reconcile",started);assertEquals(0,reconciled.code(),reconciled.error());assertEquals("OBSERVED_AFTER",json.readTree(reconciled.output()).path("observation").asText());
            try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT PAYLOAD FROM "+fixture.qualified(fixture.table("_VS"))+" WHERE ID=1 FOR UPDATE")) {
                assertTrue(rows.next());var blob=rows.getBlob(1);try{blob.setBytes(BYTES+1,new byte[]{42});assertEquals(BYTES+1,blob.length());}finally{blob.free();}
            }
            fixture.connection().commit();Path overflow=directory.resolve("overflow.odt");
            started=measured.start("overflowExport");var rejected=operator.run(true,"export","--config",operator.config.toString(),"--profile",selection.toString(),"--output",overflow.toString());measured.end("overflowExport",started);assertNotEquals(0,rejected.code());assertFalse(Files.exists(overflow));
            assertEquals(SOURCE_HASH,digest(fixture,"_VT",BYTES));measured.report.put("passed",true);measured.report.put("targetSha256",SOURCE_HASH);
        }
    }
    private void insert(OracleTestFixture fixture,String suffix,int seed)throws Exception {
        try(var input=new PatternInput(BYTES,seed);var statement=fixture.connection().prepareStatement("INSERT INTO "+fixture.qualified(fixture.table(suffix))+" VALUES(1,?)")) {
            statement.setQueryTimeout(120);statement.setBinaryStream(1,input,BYTES);assertEquals(1,statement.executeUpdate());assertEquals(0,input.remaining);
        }
    }
    private String digest(OracleTestFixture fixture,String suffix,long expectedBytes)throws Exception {
        var digest=MessageDigest.getInstance("SHA-256");long count=0;
        try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT PAYLOAD FROM "+fixture.qualified(fixture.table(suffix))+" WHERE ID=1")) {
            assertTrue(rows.next());var blob=rows.getBlob(1);try {
                assertEquals(expectedBytes,blob.length());byte[] buffer=new byte[65536];
                try(var input=blob.getBinaryStream()){int read;while((read=input.read(buffer))!=-1){digest.update(buffer,0,read);count+=read;}}
            }finally{blob.free();}
            assertFalse(rows.next());
        }
        assertEquals(expectedBytes,count);return HexFormat.of().formatHex(digest.digest());
    }
    /**
     * Bağımsız .NET SHA-256 sabitleriyle karşılaştırılacak 64 KiB döngülü test desenini sınırlı bellekle üretir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private static final class PatternInput extends InputStream {
        private final byte[] pattern=new byte[65536];private int position;private long remaining;
        PatternInput(long length,int seed){remaining=length;for(int index=0;index<pattern.length;index++)pattern[index]=(byte)(index*31+(index>>>8)*17+seed);}
        @Override public int read(){if(remaining==0)return -1;int value=pattern[position++]&255;position%=pattern.length;remaining--;return value;}
        @Override public int read(byte[] bytes,int offset,int length){Objects.checkFromIndexSize(offset,length,bytes.length);if(length==0)return 0;if(remaining==0)return -1;int count=(int)Math.min(Math.min(length,remaining),pattern.length-position);System.arraycopy(pattern,position,bytes,offset,count);position=(position+count)%pattern.length;remaining-=count;return count;}
    }
}
