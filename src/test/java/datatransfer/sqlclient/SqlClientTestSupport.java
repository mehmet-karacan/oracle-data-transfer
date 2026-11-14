package datatransfer.sqlclient;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.model.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;

/**
 * Oracle Data Transfer gerçek istemci testlerinin yerel bağlantısını sırları çıktıya taşımadan açar.
 * İstemci dosyası her kanal başlangıcında yeniden denetlenir. Hedef nesne yönetimi fixture'a aittir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class SqlClientTestSupport {
    private static final Map<ClientExecutable.Kind,ClientExecutable> clients=new EnumMap<>(ClientExecutable.Kind.class);
    static synchronized ClientExecutable client(ClientExecutable.Kind kind)throws Exception {
        var client=clients.get(kind);
        if(client==null) {
            var settings=new ObjectMapper().readTree(Files.readString(Path.of(".local/tools/clients.json")));
            client=ClientExecutable.inspect(Path.of(settings.get(kind==ClientExecutable.Kind.SQLPLUS?"sqlplus":"sqlcl").get("path").asText()),kind);clients.put(kind,client);
        }
        return client;
    }
    static SqlClientChannel open(ClientExecutable.Kind kind,Path directory)throws Exception {
        return SqlClientChannel.open(client(kind),profile(),reference->password(),directory,Duration.ofSeconds(30));
    }
    static ConnectionProfile profile()throws Exception {
        var values=new Properties();try(var reader=Files.newBufferedReader(Path.of(".local/credentials.env"),StandardCharsets.UTF_8)){values.load(reader);}
        try {
            return new ConnectionProfile(values.getProperty("ORACLE_HOST"),Integer.parseInt(values.getProperty("ORACLE_PORT")),values.getProperty("ORACLE_SERVICE_NAME"),values.getProperty("ORACLE_USER"),"test",OracleTransport.TCP);
        } finally {values.clear();}
    }
    static char[] password()throws java.io.IOException {
        var values=new Properties();try(var reader=Files.newBufferedReader(Path.of(".local/credentials.env"),StandardCharsets.UTF_8)){values.load(reader);}
        try{return values.getProperty("ORACLE_PASSWORD").toCharArray();}finally{values.clear();}
    }
}
