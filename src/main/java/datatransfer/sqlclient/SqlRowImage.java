package datatransfer.sqlclient;

import datatransfer.codec.*;
import datatransfer.model.*;
import datatransfer.oracle.OracleCapabilities;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.time.*;
import java.util.*;

/**
 * Oracle Data Transfer istemcisinin sıralı hex parçalarını tek hedef satırının tipli görüntüsüne dönüştürür.
 * Her kolon kapanmadan ve toplam boyut doğrulanmadan sonuç vermez. Hatalı akış yeniden kullanılamaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class SqlRowImage {
    private final String marker,prefix;private final List<ColumnMetadata> columns;private final int maxBytes;
    private final Map<String,EncodedValue> values=new LinkedHashMap<>();private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
    private int column,part,total;private boolean finished,failed;
    SqlRowImage(String marker,List<ColumnMetadata> columns,int maxBytes) {
        if(marker==null||!marker.matches("ODT_[A-Za-z0-9_]{1,160}")||columns.isEmpty()||maxBytes<1||maxBytes>TransferLimits.defaults().maxRowBytes())throw new IllegalArgumentException("Satır görüntüsü sınırı veya işareti geçersiz.");
        this.marker=marker;this.prefix=marker+"_DATA:";this.columns=List.copyOf(columns);this.maxBytes=maxBytes;
        var names=new HashSet<String>();for(var metadata:columns)if(!OracleIdentifier.valid(metadata.name())||!names.add(metadata.name())||type(metadata)==OracleType.BLOB||type(metadata)==OracleType.CLOB||type(metadata)==OracleType.NCLOB)throw new IllegalArgumentException("Satır görüntüsü skaler kolon gerektirir.");
    }
    String marker(){return marker;}
    boolean frame(String line){return line.startsWith(prefix);}
    void accept(String line)throws IOException {
        try {
            if(finished||failed||column>=columns.size()||!frame(line))throw invalid();
            String[] fields=line.substring(prefix.length()).split(":",-1);
            if(fields.length!=3||!fields[0].equals(Integer.toString(column))||!fields[1].equals(Integer.toString(part)))throw invalid();
            String data=fields[2];var metadata=columns.get(column);var type=type(metadata);
            if(data.equals("NULL")) {
                if(part!=0||!metadata.nullable())throw invalid();values.put(metadata.name(),new EncodedValue(type,null,null));next();
            } else if(data.equals("END")) {
                if(part==0)throw invalid();var decoded=decode(type,bytes.toByteArray());
                try(var ignored=new OracleValueCodec().decode(decoded,metadata)){}catch(java.sql.SQLException failure){throw invalid();}
                values.put(metadata.name(),decoded);next();
            } else {
                if(data.isEmpty()||data.length()>2048||(data.length()&1)!=0||!data.matches("[0-9A-F]+"))throw invalid();
                byte[] chunk=HexFormat.of().parseHex(data);int limit=type==OracleType.RAW?32767:65534;
                if(bytes.size()+chunk.length>limit||total+chunk.length>2L*maxBytes)throw invalid();
                bytes.writeBytes(chunk);total+=chunk.length;part++;
            }
        } catch(IOException|RuntimeException failure){failed=true;bytes.reset();values.clear();throw invalid();}
    }
    void finish()throws IOException {
        if(failed||column!=columns.size()) {failed=true;throw invalid();}
        if(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(values).length>maxBytes){failed=true;values.clear();throw invalid();}
        finished=true;
    }
    Map<String,EncodedValue> values(){if(!finished||failed)throw new IllegalStateException("İstemci satırı tamamlanmadı.");return Collections.unmodifiableMap(new LinkedHashMap<>(values));}
    private void next(){column++;part=0;bytes.reset();}
    private OracleType type(ColumnMetadata column){return new OracleCapabilities().supportedType(column).orElseThrow(()->new IllegalArgumentException("İstemci kolon tipi desteklenmiyor."));}
    private EncodedValue decode(OracleType type,byte[] bytes)throws IOException {
        if(type==OracleType.RAW)return new EncodedValue(type,HexFormat.of().withUpperCase().formatHex(bytes),null);
        String value=StandardCharsets.UTF_16BE.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        if(value.isEmpty())throw invalid();
        if((type==OracleType.DATE||type==OracleType.TIMESTAMP||type==OracleType.TIMESTAMP_WITH_TIME_ZONE)&&value.startsWith("-")) {
            int year=Integer.parseInt(value.substring(0,5))+1;
            value=String.format(Locale.ROOT,year<0?"%05d":"%04d",year)+value.substring(5);
        }
        if(type!=OracleType.TIMESTAMP_WITH_TIME_ZONE)return new EncodedValue(type,value,null);
        int split=value.indexOf('\n');if(split<1||split!=value.lastIndexOf('\n'))throw invalid();
        String zone=value.substring(split+1);value=value.substring(0,split);
        if(zone.matches("[+-][0-9]{2}:[0-9]{2}")) {
            if(!ZoneOffset.of(zone).equals(OffsetDateTime.parse(value).getOffset()))throw invalid();zone=null;
        } else {
            String region=zone;var matches=ZoneId.getAvailableZoneIds().stream().filter(z->z.equalsIgnoreCase(region)).toList();
            if(matches.size()!=1)throw invalid();zone=matches.getFirst();
        }
        return new EncodedValue(type,value,zone);
    }
    private IOException invalid(){return new IOException("SQL istemcisi satır protokolü geçersiz veya sınırı aşıyor.");}
    @Override public String toString(){return "SqlRowImage[columnCount="+columns.size()+", complete="+(finished&&!failed)+"]";}
}
