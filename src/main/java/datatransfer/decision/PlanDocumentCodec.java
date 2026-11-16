package datatransfer.decision;

import datatransfer.conflict.*;
import datatransfer.model.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Oracle Data Transfer özgün önizlemesini ve tam karar kümesini iki sınırlı akış halinde birlikte taşır.
 * Yürütülebilir nesne yüklemez. Şifreli belgeden okunan sonuç paketle yeniden DecisionPlanner doğrulamasına girmelidir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class PlanDocumentCodec {
    private static final byte[] MAGIC="ODTPLAN1".getBytes(StandardCharsets.US_ASCII);
    /** Önce boyutları açık dosya oluşturmadan ölçer. Sonra aynı önizleme ve kararları çağıranın akışına yazar. */
    public void write(Preview preview,DecisionSet decisions,OutputStream output,long maximum)throws IOException {
        try {
            limit(maximum);bindings(preview,decisions);var previewCodec=new PreviewCodec();var decisionCodec=new DecisionCodec();
            var first=new CountedOutput(OutputStream.nullOutputStream(),maximum-24);previewCodec.write(preview,first,maximum-24);
            var second=new CountedOutput(OutputStream.nullOutputStream(),maximum-24);decisionCodec.write(decisions,second,maximum-24);
            if(second.count>maximum-24-first.count)throw invalid();
            var header=new DataOutputStream(output);header.write(MAGIC);header.writeLong(first.count);header.writeLong(second.count);
            var actualFirst=new CountedOutput(output,first.count);previewCodec.write(preview,actualFirst,first.count);if(actualFirst.count!=first.count)throw invalid();
            var actualSecond=new CountedOutput(output,second.count);decisionCodec.write(decisions,actualSecond,second.count);if(actualSecond.count!=second.count)throw invalid();
        }catch(IOException|RuntimeException failure){throw invalid();}
    }
    /** İki bölümün de tam uzunluğunu, dosya sonunu ve ortak önizleme bağını doğrular. Çağıranın akışını kapatmaz. */
    public Inputs read(InputStream input,long maximum)throws IOException {
        try {
            limit(maximum);var header=new DataInputStream(input);if(!Arrays.equals(MAGIC,header.readNBytes(MAGIC.length)))throw invalid();
            long previewBytes=header.readLong(),decisionBytes=header.readLong();
            if(previewBytes<1||decisionBytes<1||previewBytes>maximum-24||decisionBytes>maximum-24-previewBytes)throw invalid();
            var first=new SegmentInput(input,previewBytes);var preview=new PreviewCodec().read(first,previewBytes);if(first.remaining!=0)throw invalid();
            var second=new SegmentInput(input,decisionBytes);var decisions=new DecisionCodec().read(second,decisionBytes);if(second.remaining!=0||input.read()!=-1)throw invalid();
            bindings(preview,decisions);return new Inputs(preview,decisions);
        }catch(IOException|RuntimeException failure){throw invalid();}
    }
    private void bindings(Preview preview,DecisionSet decisions)throws IOException {
        if(!new DecisionBindings().check(preview,decisions).valid()||decisions.rows().size()!=preview.rows().size())throw invalid();
        var sources=new HashSet<SourceRowId>();decisions.rows().forEach(row->sources.add(row.source()));if(!sources.equals(preview.rows().keySet()))throw invalid();
    }
    private void limit(long maximum)throws IOException {if(maximum<=24||maximum>TransferLimits.defaults().maxUncompressedBytes())throw invalid();}
    private IOException invalid(){return new IOException("Plan belgesinin bölümleri eksik, fazla, değişmiş veya boyut sınırının dışında.");}
    /**
     * Aynı kaynağa bağlı önizleme ve karar girdilerini taşır. Tek başına uygulama yetkisi değildir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    public record Inputs(Preview preview,DecisionSet decisions){}
    /**
     * Serileştirme boyutunu sınırlar ve açık içeriği toplam belleğe almadan sayar.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private final class CountedOutput extends OutputStream {
        private final OutputStream output;private final long maximum;private long count;
        CountedOutput(OutputStream output,long maximum){this.output=output;this.maximum=maximum;}
        @Override public void write(int value)throws IOException {if(count==maximum)throw invalid();output.write(value);count++;}
        @Override public void write(byte[] data,int offset,int length)throws IOException {Objects.checkFromIndexSize(offset,length,data.length);if(length>maximum-count)throw invalid();output.write(data,offset,length);count+=length;}
    }
    /**
     * Önizleme okuyucusunun tamponlamasının karar bölümünü tüketmesini engeller. Eksik bölümde hata verir.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    private final class SegmentInput extends InputStream {
        private final InputStream input;private long remaining;
        SegmentInput(InputStream input,long remaining){this.input=input;this.remaining=remaining;}
        @Override public int read()throws IOException {if(remaining==0)return -1;int value=input.read();if(value<0)throw invalid();remaining--;return value;}
        @Override public int read(byte[] data,int offset,int length)throws IOException {
            Objects.checkFromIndexSize(offset,length,data.length);if(length==0)return 0;if(remaining==0)return -1;
            int count=input.read(data,offset,(int)Math.min(length,remaining));if(count<0)throw invalid();remaining-=count;return count;
        }
    }
}
