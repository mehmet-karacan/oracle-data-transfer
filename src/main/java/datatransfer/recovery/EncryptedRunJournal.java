package datatransfer.recovery;

import datatransfer.archive.RecipientKey;
import datatransfer.archive.SigningKey;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Oracle Data Transfer olaylarını plan bağı ve geçiş denetimiyle imzalı şifreli dosyaya yazar.
 * Hatalı yazım sonrası devamı engeller. Mevcut günlük açılıp yeniden uygulanamaz.
 * Dosya kilidi aynı planın başka adla çalıştırılmasını engellemez. Yürütücü ayrıca çalışma kilidi tutmalıdır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class EncryptedRunJournal implements RunJournal {
    private final RunBinding binding;
    private final JournalFrameFile file;
    private final RunJournalState machine;
    private final RunEventCodec codec=new RunEventCodec();
    private boolean failed;
    private boolean closed;
    private EncryptedRunJournal(RunBinding binding,JournalFrameFile file){this.binding=binding;this.file=file;machine=new RunJournalState(binding);}

    /** Yeni dosyada plan bağını kalıcı yazar. Başarısız başlangıcın kısmi dosyasını silmez. */
    public static EncryptedRunJournal create(Path path,RunBinding binding,RecipientKey recipient,SigningKey signer)throws IOException {
        Objects.requireNonNull(binding);var file=JournalFrameFile.create(path,binding.runId(),recipient,signer);
        try {
            var journal=new EncryptedRunJournal(binding,file);file.appendDurable(journal.codec.encode(new RunEvent.Header(binding)));return journal;
        }catch(IOException|RuntimeException error){try{file.close();}catch(IOException ignored){}throw new IOException("Şifreli işlem günlüğü başlatılamadı.");}
    }
    /** Günlüğün sabit plan kapsamını verir. */
    @Override public RunBinding binding(){return binding;}
    /** Son başarılı kalıcı olayın aşamasını verir. Dosya kaybı veya commit sonucu hakkında ek güvence değildir. */
    @Override public synchronized RunState state(){return machine.state();}
    /** Olay geçişini önce denetler ve bellekteki aşamayı yalnız kalıcı yazım sonrasında değiştirir. */
    @Override public synchronized void appendDurable(RunEvent event)throws IOException {
        try {
            if(failed||closed)throw new IOException();var accept=machine.check(event);byte[] encoded=codec.encode(event);
            file.appendDurable(encoded);accept.run();
        }catch(IOException|RuntimeException error){failed=true;throw new IOException("İşlem günlüğü olayı kalıcı yazılamadı. Aynı yazıcıyla devam edilemez.");}
    }
    /** Dosya kilidini bırakır. Terminal durum eklemez ve veritabanında işlem yapmaz. */
    @Override public synchronized void close()throws IOException {if(!closed){closed=true;file.close();}}
}
