package datatransfer.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.*;
import java.io.*;
import java.util.*;

/**
 * Oracle Data Transfer kararlarını sürüm, kayıt eylemi ve kolon izinleriyle birlikte akış üzerinden özetler.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class DecisionHashes {
    /** Karar değişikliği veya yeni revision için farklı SHA-256 özeti üretir. Açık dosya oluşturmaz. */
    public String hash(DecisionSet decisions)throws IOException {
        var mapper=new ObjectMapper();MessageDigest digest;
        try{digest=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException error){throw new IllegalStateException(error);}
        try(var output=new DigestOutputStream(OutputStream.nullOutputStream(),digest);var json=mapper.getFactory().createGenerator(output)) {
            json.writeStartObject();json.writeNumberField("formatVersion",decisions.formatVersion());json.writeNumberField("revision",decisions.revision());
            json.writeStringField("packageHash",decisions.packageHash());json.writeStringField("profileHash",decisions.profileHash());json.writeStringField("previewHash",decisions.previewHash());
            json.writeFieldName("target");mapper.writeValue(json,decisions.target());json.writeArrayFieldStart("rows");
            for(var row:decisions.rows()) {
                json.writeStartObject();json.writeFieldName("source");mapper.writeValue(json,row.source());json.writeStringField("action",row.action().name());
                json.writeFieldName("target");mapper.writeValue(json,row.target());
                json.writeArrayFieldStart("updateColumns");for(String column:new TreeSet<>(row.updateColumns()))json.writeString(column);json.writeEndArray();
                json.writeArrayFieldStart("nullOverwriteColumns");for(String column:new TreeSet<>(row.nullOverwriteColumns()))json.writeString(column);json.writeEndArray();json.writeEndObject();
            }
            json.writeEndArray();json.writeEndObject();
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
