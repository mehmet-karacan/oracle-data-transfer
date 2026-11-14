package datatransfer.conflict;

import datatransfer.model.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.io.IOException;
import java.security.*;
import java.util.*;

/**
 * Oracle Data Transfer önizlemesini profil içeriğine ve zaman damgasından bağımsız hedef şemasına bağlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class PreviewHashes {
    private final ObjectMapper mapper=new ObjectMapper();
    /** Profilin sıralı seçim kurallarını ve bütün alanlarını SHA-256 ile özetler. */
    public String profile(Profile profile)throws IOException{return hash(mapper.valueToTree(profile));}
    /** Hedef kimliği ve metadata içeriğini özetler. Keşif zamanı özete dahil edilmez. */
    public String metadata(MetadataSnapshot snapshot)throws IOException {
        var root=mapper.createObjectNode();root.set("identity",mapper.valueToTree(snapshot.identity()));root.put("side",snapshot.side().name());
        var tables=root.putArray("tables");
        for(var table:snapshot.tables().values().stream().sorted(Comparator.comparing((TableMetadata t)->t.table().owner()).thenComparing(t->t.table().name())).toList()) {
            ObjectNode node=mapper.valueToTree(table);
            strings(node,"enabledPolicies",table.enabledPolicies());strings(node,"privileges",table.privileges());
            for(int i=0;i<table.triggers().size();i++)strings((ObjectNode)node.get("triggers").get(i),"writtenColumns",table.triggers().get(i).writtenColumns());
            tables.add(node);
        }
        var sequences=root.putArray("sequences");
        snapshot.sequences().values().stream().sorted(Comparator.comparing((SequenceMetadata s)->s.sequence().owner()).thenComparing(s->s.sequence().name())).forEach(s->sequences.add(mapper.valueToTree(s)));
        root.set("issues",mapper.valueToTree(snapshot.issues()));return hash(root);
    }
    private void strings(ObjectNode node,String name,Set<String> values){var array=node.putArray(name);values.stream().sorted().forEach(array::add);}
    private String hash(JsonNode value)throws IOException {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(canonical(value))));}
        catch(NoSuchAlgorithmException error){throw new IllegalStateException(error);}
    }
    private JsonNode canonical(JsonNode value) {
        if(value.isObject()) {
            var result=mapper.createObjectNode();var names=new TreeSet<String>();value.fieldNames().forEachRemaining(names::add);
            for(String name:names)result.set(name,canonical(value.get(name)));return result;
        }
        if(value.isArray()){var result=mapper.createArrayNode();for(var child:value)result.add(canonical(child));return result;}
        return value;
    }
}
