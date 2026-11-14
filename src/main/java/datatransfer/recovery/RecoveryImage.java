package datatransfer.recovery;

import com.fasterxml.jackson.databind.ObjectMapper;
import datatransfer.codec.*;
import datatransfer.conflict.TargetRowId;
import datatransfer.model.OracleIdentifier;
import java.io.*;
import java.security.*;
import java.util.*;

/**
 * Oracle Data Transfer kurtarma görüntüsünde kolonların tipli değerlerini SHA-256 özetleriyle karşılaştırır.
 * Açık skaler içerikleri ikinci kez saklamaz. Eski değerlerin aslı şifreli günlükte kalır ve otomatik geri dönüş yapılmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record RecoveryImage(TargetRowId target,Map<String,String> columns) {
    private static final ObjectMapper JSON=new ObjectMapper();
    public RecoveryImage {
        Objects.requireNonNull(target);columns=Map.copyOf(columns);
        if(columns.isEmpty()||columns.entrySet().stream().anyMatch(e->!OracleIdentifier.valid(e.getKey())||!e.getValue().matches("[0-9a-f]{64}")))throw new IllegalArgumentException("Kurtarma görüntüsü kolon veya özet kapsamı geçersiz.");
    }
    /** Tam görüntünün kolon adlarını ve tipli içerik özetlerini üretir. LOB paket kimliğini karşılaştırmaya katmaz. */
    public static RecoveryImage from(TargetRowId target,Map<String,EncodedValue> values)throws IOException {
        var hashes=new LinkedHashMap<String,String>();for(var entry:values.entrySet())hashes.put(entry.getKey(),hash(entry.getValue()));return new RecoveryImage(target,hashes);
    }
    /** Aynı kolon kümesindeki bütün değerlerin özetlerini karşılaştırır. Hedefte sorgu veya veri değişikliği yapmaz. */
    public boolean matches(Map<String,EncodedValue> values)throws IOException {
        return columns.keySet().equals(values.keySet())&&columns.equals(from(target,values).columns());
    }
    private static String hash(EncodedValue value)throws IOException {
        try {
            if(value.lob()!=null){var lob=value.lob();value=new EncodedValue(value.type(),null,null,new LobReference("content",lob.byteLength(),lob.characterLength(),lob.sha256()));}
            var digest=MessageDigest.getInstance("SHA-256");try(var output=new DigestOutputStream(OutputStream.nullOutputStream(),digest)){JSON.writeValue(output,value);}
            return HexFormat.of().formatHex(digest.digest());
        }catch(NoSuchAlgorithmException error){throw new IllegalStateException("SHA-256 kullanılamıyor.");}
    }
    @Override public String toString(){return "RecoveryImage[columnCount="+columns.size()+"]";}
}
