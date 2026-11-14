package datatransfer.conflict;

import datatransfer.model.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.io.IOException;
import java.io.OutputStream;
import java.security.*;
import java.util.*;

/**
 * Oracle Data Transfer önizlemesini profil, hedef şema, referans kataloğu ve kayıt ön görüntülerine bağlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class PreviewHashes {
    private final ObjectMapper mapper=new ObjectMapper();
    /** Profilin sıralı seçim kurallarını ve bütün alanlarını SHA-256 ile özetler. */
    public String profile(Profile profile)throws IOException{return hash(mapper.valueToTree(profile));}
    /** Satır ön görüntülerini ve SCN değerini de bağlar. Bütün önizlemeyi tek JSON ağacına toplamaz. */
    public String preview(Preview preview)throws IOException {
        MessageDigest digest=digest();var images=new HashMap<TargetRowId,ImageDigest>();
        try(var output=new DigestOutputStream(OutputStream.nullOutputStream(),digest);var json=mapper.getFactory().createGenerator(output)) {
            json.writeStartObject();json.writeNumberField("formatVersion",1);
            json.writeStringField("packageHash",preview.packageHash());json.writeStringField("profileHash",preview.profileHash());json.writeStringField("metadataHash",preview.metadataHash());
            json.writeNumberField("targetScn",preview.targetScn());json.writeFieldName("target");mapper.writeValue(json,canonical(mapper.valueToTree(preview.target().identity())));
            json.writeArrayFieldStart("approvedTriggerHashes");for(String value:new TreeSet<>(preview.approvedTriggerHashes()))json.writeString(value);json.writeEndArray();
            json.writeBooleanField("referencesComplete",preview.references().complete());json.writeArrayFieldStart("incomingReferences");
            for(var parent:preview.references().incoming().keySet().stream().sorted(Comparator.comparing(TableId::owner).thenComparing(TableId::name)).toList()) {
                json.writeStartObject();json.writeFieldName("parent");mapper.writeValue(json,canonical(mapper.valueToTree(parent)));json.writeArrayFieldStart("relations");
                for(var relation:preview.references().incoming().get(parent))mapper.writeValue(json,canonical(mapper.valueToTree(relation)));
                json.writeEndArray();json.writeEndObject();
            }
            json.writeEndArray();
            json.writeArrayFieldStart("rows");
            for(var entry:preview.rows().entrySet()) {
                var row=entry.getValue();json.writeStartObject();json.writeFieldName("source");mapper.writeValue(json,canonical(mapper.valueToTree(entry.getKey())));
                json.writeFieldName("matchSource");mapper.writeValue(json,canonical(mapper.valueToTree(row.match().source())));
                json.writeStringField("status",row.match().status().name());json.writeStringField("reason",row.match().reason().name());
                json.writeArrayFieldStart("candidates");
                for(var candidate:row.match().candidates()) {
                    var stored=images.get(candidate.target());
                    if(stored==null){stored=new ImageDigest(candidate.preimage(),hash(mapper.valueToTree(candidate.preimage())));images.put(candidate.target(),stored);}
                    else if(!stored.values().equals(candidate.preimage()))throw new IllegalArgumentException("Önizlemedeki aynı hedefin görüntüleri tutarsız.");
                    json.writeStartObject();json.writeFieldName("target");mapper.writeValue(json,canonical(mapper.valueToTree(candidate.target())));
                    json.writeFieldName("rule");mapper.writeValue(json,canonical(mapper.valueToTree(candidate.rule())));json.writeStringField("preimageHash",stored.hash());json.writeEndObject();
                }
                json.writeEndArray();json.writeArrayFieldStart("differences");
                for(var difference:row.differences())mapper.writeValue(json,canonical(mapper.valueToTree(difference)));
                json.writeEndArray();json.writeEndObject();
            }
            json.writeEndArray();json.writeEndObject();
        }
        return HexFormat.of().formatHex(digest.digest());
    }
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
        return HexFormat.of().formatHex(digest().digest(mapper.writeValueAsBytes(canonical(value))));
    }
    private MessageDigest digest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException error){throw new IllegalStateException(error);}}
    private JsonNode canonical(JsonNode value) {
        if(value.isObject()) {
            var result=mapper.createObjectNode();var names=new TreeSet<String>();value.fieldNames().forEachRemaining(names::add);
            for(String name:names)result.set(name,canonical(value.get(name)));return result;
        }
        if(value.isArray()){var result=mapper.createArrayNode();for(var child:value)result.add(canonical(child));return result;}
        return value;
    }
    /**
     * Tekil hedef ön görüntüsünün özetini aynı önizleme boyunca yeniden kullanır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private record ImageDigest(Map<String,datatransfer.codec.EncodedValue> values,String hash){}
}
