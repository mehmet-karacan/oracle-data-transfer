package datatransfer.recovery;

import datatransfer.decision.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer aynı planın farklı dosya veya çalışma kimliğiyle yerelde tekrar başlatılmasını sınar.
 * Kapanmış çalışma kaydı korunur. Başka bilgisayar veya yerel kayıt kaybı için tek uygulama güvencesi vermez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class LocalRunGuardTest {
    @TempDir Path directory;
    @Test void samePlanIsBlockedWhileHeldAndAfterCloseEvenWithAnotherRunId()throws Exception {
        var binding=binding();var other=copy(binding,UUID.randomUUID(),binding.planHash());
        try(var guard=LocalRunGuard.acquire(directory,binding)) {
            guard.requireHeld(binding);assertThrows(IOException.class,()->LocalRunGuard.acquire(directory,other));
            assertThrows(IOException.class,()->guard.requireHeld(other));
        }
        assertThrows(IOException.class,()->LocalRunGuard.acquire(directory,other));
        try(var files=Files.list(directory)){assertEquals(1,files.count());}
    }
    @Test void differentReviewedPlanGetsAnIndependentClaim()throws Exception {
        var binding=binding();var next=copy(binding,UUID.randomUUID(),"f".repeat(64));
        try(var first=LocalRunGuard.acquire(directory,binding);var second=LocalRunGuard.acquire(directory,next)){first.requireHeld(binding);second.requireHeld(next);}
        try(var files=Files.list(directory)){assertEquals(2,files.count());}
    }
    @Test void closingDoesNotRemoveClaimAndClosedGuardCannotAuthorizeApply()throws Exception {
        var binding=binding();var guard=LocalRunGuard.acquire(directory,binding);guard.close();guard.close();
        assertThrows(IOException.class,()->guard.requireHeld(binding));assertThrows(IOException.class,()->LocalRunGuard.acquire(directory,binding));
    }
    @Test void damagedExistingClaimIsNotSilentlyReplaced()throws Exception {
        var binding=binding();try(var guard=LocalRunGuard.acquire(directory,binding)){guard.requireHeld(binding);}
        Path path;try(var files=Files.list(directory)){path=files.findFirst().orElseThrow();}Files.writeString(path,"partial claim");
        assertThrows(IOException.class,()->LocalRunGuard.acquire(directory,binding));assertEquals("partial claim",Files.readString(path));
    }
    private RunBinding binding()throws Exception{return RunEventCodecTest.binding(List.of(new RowDecision(RunEventCodecTest.source(),DecisionAction.INSERT_PRESERVE,null,Set.of(),Set.of())));}
    private RunBinding copy(RunBinding binding,UUID id,String plan){return new RunBinding(binding.formatVersion(),id,binding.packageId(),binding.packageHash(),binding.profileHash(),binding.previewHash(),binding.metadataHash(),binding.decisionHash(),plan,binding.target(),binding.decisionRevision(),binding.rowCount());}
}
