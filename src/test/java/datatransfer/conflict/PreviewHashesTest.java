package datatransfer.conflict;

import datatransfer.model.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer şema özetinin keşif saatinden bağımsız olup hedef ve erişim değişikliklerini yakaladığını sınar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class PreviewHashesTest {
    private final PreviewHashes hashes=new PreviewHashes();
    @Test void inspectionTimeAndMapInsertionOrderDoNotInvalidateIdenticalMetadata()throws Exception {
        var a=table("A",Set.of("SELECT","INSERT"));var b=table("B",Set.of("SELECT"));
        var first=new LinkedHashMap<TableId,TableMetadata>();first.put(a.table(),a);first.put(b.table(),b);
        var reversed=new LinkedHashMap<TableId,TableMetadata>();reversed.put(b.table(),b);reversed.put(a.table(),a);
        assertEquals(hashes.metadata(snapshot(first,Instant.EPOCH,"TARGET")),hashes.metadata(snapshot(reversed,Instant.now(),"TARGET")));
    }
    @Test void targetIdentityAndPrivilegeChangesInvalidateTheDigest()throws Exception {
        var a=table("A",Set.of("SELECT","INSERT"));var b=table("A",Set.of("SELECT"));
        String hash=hashes.metadata(snapshot(Map.of(a.table(),a),Instant.EPOCH,"TARGET"));
        assertNotEquals(hash,hashes.metadata(snapshot(Map.of(a.table(),a),Instant.EPOCH,"OTHER")));
        assertNotEquals(hash,hashes.metadata(snapshot(Map.of(b.table(),b),Instant.EPOCH,"TARGET")));
    }
    private MetadataSnapshot snapshot(Map<TableId,TableMetadata> tables,Instant time,String db) {
        return new MetadataSnapshot(new TargetIdentity(db,db,"PDB","SERVICE","USER","OWNER",19,"19","driver"),MetadataSide.TARGET,tables,Map.of(),List.of(),time);
    }
    private TableMetadata table(String name,Set<String> privileges) {
        return new TableMetadata(new TableId("OWNER",name),false,Map.of(),List.of(),List.of(),List.of(),true,true,Set.of(),privileges);
    }
}
