package datatransfer.archive;

import java.io.*;
import java.nio.file.Path;
import java.nio.charset.*;
import java.security.DigestInputStream;
import java.util.*;
import datatransfer.model.*;
import datatransfer.codec.*;

/**
 * Oracle Data Transfer paketinin imzasını, tüm parçalarını ve kayıt ilişkili LOB referanslarını yükleme öncesinde doğrular.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class PackageVerifier {
    /** Yalnız bütün içerik kontrolleri başarılıysa okunabilir doğrulanmış paket döndürür. Veritabanına bağlanmaz. */
    public VerifiedPackage verify(Path path,KeyProvider keys)throws IOException {
        FramedArchive archive=null;PackagePayload payload=null;
        try {
            archive=FramedArchive.open(path);var crypto=new JoseCodec();var id=archive.packageId();
            String signed=PackagePayload.ascii(crypto.decrypt(PackagePayload.ascii(archive.readManifest()),new CryptoContext(id,-1,"MANIFEST"),keys,12*1024*1024));
            var manifest=new ManifestCodec().decode(crypto.verify(signed,id,keys));
            if(!manifest.packageId().equals(id)||manifest.chunks().size()!=archive.chunkCount())throw PackagePayload.invalid();
            payload=new PackagePayload(archive,manifest,keys);
            var rows=new LinkedHashMap<SourceRowId,VerifiedPackage.RowLocation>();var lobs=new HashMap<String,VerifiedPackage.LobEntry>();
            validatePayload(payload,manifest,rows,lobs);String hash=payload.fileHash();
            return new VerifiedPackage(manifest,payload,hash,rows,lobs);
        } catch(IOException|RuntimeException error){
            try{if(payload!=null)payload.close();else if(archive!=null)archive.close();}catch(IOException ignored){}
            throw PackagePayload.invalid();
        }
    }
    private void validatePayload(PackagePayload payload,PackageManifest manifest,Map<SourceRowId,VerifiedPackage.RowLocation> rows,Map<String,VerifiedPackage.LobEntry> lobs)throws IOException {
        var groups=new HashMap<String,List<ChunkDescriptor>>();var definitions=new HashMap<TableId,TableProfile>();var tables=new HashMap<TableId,TableMetadata>();var counts=new HashMap<TableId,Long>();
        manifest.profile().tables().forEach(table->{definitions.put(table.table(),table);counts.put(table.table(),0L);});manifest.tables().forEach(table->tables.put(table.table(),table));
        for(var chunk:manifest.chunks())if(chunk.kind().equals("LOB"))groups.computeIfAbsent(chunk.contentId(),key->new ArrayList<>()).add(chunk);
        var codec=new RowJsonCodec();var limits=manifest.profile().limits();var source=SourceDatabaseIdentity.from(manifest.source());
        for(var chunk:manifest.chunks())if(chunk.kind().equals("ROWS")) {
            byte[] plain=payload.chunk(chunk);var input=new ByteArrayInputStream(plain);Optional<RowEnvelope> next;
            while(input.available()>0) {
                int offset=plain.length-input.available();next=codec.readNext(input,limits.maxRowBytes());if(next.isEmpty())throw PackagePayload.invalid();var row=next.get();
                var definition=definitions.get(row.id().table());
                if(definition==null||!row.id().source().equals(source)||!row.id().key().columns().equals(definition.key().columns())||rows.size()>=limits.maxRows())throw PackagePayload.invalid();
                var included=definition.columns().stream().filter(ColumnRule::included).toList();var names=new HashSet<String>();included.forEach(column->names.add(column.name()));
                if(!row.values().keySet().equals(names))throw PackagePayload.invalid();
                for(var column:included)validateValue(row.values().get(column.name()),column,tables.get(row.id().table()).columns().get(column.name()),groups,lobs);
                var location=new VerifiedPackage.RowLocation(chunk.sequence(),offset,plain.length-input.available()-offset);
                if(rows.put(row.id(),location)!=null)throw PackagePayload.invalid();counts.compute(row.id().table(),(table,count)->count+1);
            }
        }
        if(rows.size()!=manifest.rowCount()||!lobs.keySet().equals(groups.keySet()))throw PackagePayload.invalid();
        for(var count:manifest.tableCounts())if(!Objects.equals(counts.get(count.table()),count.rows()))throw PackagePayload.invalid();
        for(var lob:lobs.values())validateLob(payload,lob);
    }
    private void validateValue(EncodedValue value,ColumnRule rule,ColumnMetadata column,Map<String,List<ChunkDescriptor>> groups,Map<String,VerifiedPackage.LobEntry> lobs)throws IOException {
        if(value.type()!=rule.type())throw PackagePayload.invalid();
        if(rule.masked()) {
            String expected=rule.maskValue()==null?null:rule.maskValue().value();
            if(expected==null){if(value.value()!=null||value.lob()!=null)throw PackagePayload.invalid();}
            else if(rule.type()==OracleType.CHAR||rule.type()==OracleType.NCHAR) {
                if(value.value()==null||!value.value().startsWith(expected)||!value.value().substring(expected.length()).chars().allMatch(c->c==' '))throw PackagePayload.invalid();
            } else if(!value.equals(new EncodedValue(rule.type(),expected,null)))throw PackagePayload.invalid();
        }
        if(value.lob()==null) {
            try(var bind=new OracleValueCodec().decode(value,column)){}catch(java.sql.SQLException error){throw PackagePayload.invalid();}
            return;
        }
        var ref=value.lob();var chunks=groups.get(ref.id());if(chunks==null||chunks.stream().mapToLong(ChunkDescriptor::plainBytes).sum()!=ref.byteLength())throw PackagePayload.invalid();
        var old=lobs.putIfAbsent(ref.id(),new VerifiedPackage.LobEntry(ref,chunks));if(old!=null&&!old.reference().equals(ref))throw PackagePayload.invalid();
    }
    private void validateLob(PackagePayload payload,VerifiedPackage.LobEntry entry)throws IOException {
        var digest=PackageDigests.newDigest();long characters=-1;
        try(var input=new DigestInputStream(payload.lob(entry.chunks()),digest)) {
            if(entry.reference().characterLength()<0)input.transferTo(OutputStream.nullOutputStream());
            else try(var reader=new InputStreamReader(input,StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT))) {
                characters=0;char[] buffer=new char[8192];int count;while((count=reader.read(buffer))!=-1)characters+=count;
            }
        }
        if(characters!=entry.reference().characterLength()||!HexFormat.of().formatHex(digest.digest()).equals(entry.reference().sha256()))throw PackagePayload.invalid();
    }
}
