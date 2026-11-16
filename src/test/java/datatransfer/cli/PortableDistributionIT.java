package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.model.*;
import datatransfer.oracle.OracleTestFixture;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer dağıtımını kurulu Java yolu olmadan ayrı Windows süreçlerinde ve gerçek Oracle fixture'ıyla sınar.
 * Dosyaları bağımsız özetler, çalışma zamanı lisanslarını ve runtime bağımlılık kapsamını kontrol eder.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class PortableDistributionIT {
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();
    private Path distribution(){return Path.of(System.getProperty("odt.portable.path","target/portable-development")).toAbsolutePath().normalize();}
    @Test void runsWithoutInstalledJavaAndIgnoresInheritedJavaOptions()throws Exception {
        Path launcher=distribution().resolve("odt.cmd");assertTrue(Files.isRegularFile(launcher),"Taşınabilir başlatıcı gerekli.");
        try(var operator=new OperatorTestEnvironment(directory)) {
            var result=operator.runPortable(launcher,false,"--help");assertEquals(0,result.code(),result.error());assertTrue(result.output().contains("Oracle Data Transfer"));assertTrue(result.output().contains("apply"));assertTrue(result.error().isEmpty());
        }
    }
    @Test void inventoryMatchesAllDeliveredFilesAndRetainsRuntimeAndDependencyNotices()throws Exception {
        Path root=distribution();assertTrue(Files.isRegularFile(root.resolve("manifest.json")),"Dağıtım manifesti gerekli.");var manifest=json.readTree(root.resolve("manifest.json").toFile());
        assertEquals("21.0.13+9-LTS",manifest.get("runtimeVersion").asText());assertEquals("windows-x64",manifest.get("platform").asText());var listed=new HashSet<Path>();
        for(var entry:manifest.get("files")) {
            Path path=root.resolve(entry.get("path").asText()).normalize();assertTrue(path.startsWith(root));assertTrue(listed.add(path));assertTrue(Files.isRegularFile(path));assertEquals(entry.get("bytes").asLong(),Files.size(path));
            var digest=MessageDigest.getInstance("SHA-256");try(var input=Files.newInputStream(path)){byte[] buffer=new byte[65536];int count;while((count=input.read(buffer))!=-1)digest.update(buffer,0,count);}
            assertEquals(entry.get("sha256").asText(),HexFormat.of().formatHex(digest.digest()));for(Path part:root.relativize(path))assertNotEquals(".local",part.toString());assertFalse(path.toString().endsWith(".p12"));
        }
        try(var paths=Files.walk(root)){assertEquals(listed,paths.filter(Files::isRegularFile).filter(path->!path.equals(root.resolve("manifest.json"))).collect(java.util.stream.Collectors.toSet()));}
        assertTrue(Files.isRegularFile(root.resolve("runtime/legal/java.base/LICENSE")));assertTrue(Files.isRegularFile(root.resolve("runtime/NOTICE")));
        var bom=json.readTree(root.resolve("metadata/bom.json").toFile());assertEquals("CycloneDX",bom.get("bomFormat").asText());var names=new HashSet<String>();bom.get("components").forEach(item->names.add(item.get("name").asText()));
        assertTrue(names.contains("ojdbc17"));assertTrue(names.contains("oraclepki"));assertTrue(names.contains("nimbus-jose-jwt"));assertFalse(names.contains("junit-jupiter"));try(var jars=Files.list(root.resolve("lib"))){assertTrue(jars.allMatch(path->path.toString().endsWith(".jar")));}
        for(var component:bom.get("components")) {
            Path jar=root.resolve("lib").resolve(component.get("name").asText()+"-"+component.get("version").asText()+".jar");assertTrue(Files.isRegularFile(jar));
            String expected=null;for(var hash:component.get("hashes"))if(hash.get("alg").asText().equals("SHA-256"))expected=hash.get("content").asText();assertNotNull(expected);
            assertEquals(expected,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar))));assertTrue(component.get("licenses").size()>0);
        }
        try(var oracleJar=new java.util.jar.JarFile(root.resolve("lib/ojdbc17-23.26.4.0.0.jar").toFile())){assertNotNull(oracleJar.getJarEntry("META-INF/license.txt"));}
        try(var pkiJar=new java.util.jar.JarFile(root.resolve("lib/oraclepki-23.26.4.0.0.jar").toFile())){assertNotNull(pkiJar.getJarEntry("META-INF/license.txt"));}
    }
    @Test void exportsAndVerifiesActualOracleRowsUsingOnlyBundledRuntimeAndLibraries()throws Exception {
        Path launcher=distribution().resolve("odt.cmd");assertTrue(Files.isRegularFile(launcher),"Taşınabilir başlatıcı gerekli.");
        try(var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
            fixture.createTable("_PORTABLE","ID NUMBER PRIMARY KEY,NOTE VARCHAR2(80 CHAR)");String table=fixture.qualified(fixture.table("_PORTABLE"));
            fixture.execute("INSERT INTO "+table+" VALUES(1,'portable-private-value')");fixture.execute("INSERT INTO "+table+" VALUES(2,'not-selected')");fixture.connection().commit();fixture.awaitFlashbackReady("_PORTABLE");
            var definition=fixture.profileTable("_PORTABLE",List.of("ID"),List.of(new ColumnRule("ID",OracleType.NUMBER,false,true,false,true),new ColumnRule("NOTE",OracleType.VARCHAR2,true,true,false,false)));
            var profile=new Profile(1,"portable-test",List.of(definition),List.of(new RootSelection(definition.table(),List.of(new FilterPredicate("ID",FilterOperator.EQ,List.of(new OracleValue(OracleType.NUMBER,"1")))),List.of())),List.of(),TransferLimits.defaults());
            Path selected=directory.resolve("profile with spaces.json"),archive=directory.resolve("package with spaces.odtp");json.writeValue(selected.toFile(),profile);
            var exported=operator.runPortable(launcher,true,"export","--config",operator.config.toString(),"--profile",selected.toString(),"--output",archive.toString());assertEquals(0,exported.code(),exported.error());assertEquals(1,json.readTree(exported.output()).get("rowCount").asInt());
            var verified=operator.runPortable(launcher,false,"verify","--config",operator.config.toString(),"--package",archive.toString());assertEquals(0,verified.code(),verified.error());assertEquals(json.readTree(exported.output()).get("sha256"),json.readTree(verified.output()).get("sha256"));assertFalse(exported.output().contains("portable-private-value"));
        }
    }
    @Test void deliveredOperatorGuidesKeepTheirLocalLinksInsideThePackage()throws Exception {
        Path root=distribution(),operations=root.resolve("docs/operations");assertTrue(Files.isDirectory(operations));int checked=0;
        var pattern=java.util.regex.Pattern.compile("\\[[^\\]]*\\]\\(([^\\s)]+)\\)");
        try(var documents=Files.walk(operations)) {
            for(Path document:documents.filter(path->Files.isRegularFile(path)&&path.toString().endsWith(".md")).toList()) {
                var links=pattern.matcher(Files.readString(document));
                while(links.find()) {
                    String target=links.group(1);if(target.startsWith("#")||target.matches("[A-Za-z][A-Za-z0-9+.-]*:.*"))continue;
                    String local=target.split("#",2)[0];if(local.isEmpty())continue;
                    local=java.net.URLDecoder.decode(local.replace("+","%2B"),java.nio.charset.StandardCharsets.UTF_8);
                    Path resolved=document.getParent().resolve(local).normalize();assertTrue(resolved.startsWith(root),"Paket dışı belge bağlantısı.");
                    assertTrue(Files.exists(resolved),root.relativize(document)+" -> "+target);checked++;
                }
            }
        }
        assertTrue(checked>0,"Operatör rehberlerinde yerel belge bağlantısı bekleniyor.");
    }
}
