package datatransfer.execution;

import java.util.Objects;
import java.util.UUID;

/**
 * Oracle Data Transfer yürütücüsünün bildiği sonucu ve terminal günlüğün kalıcı yazılıp yazılmadığını taşır.
 * Hassas kayıt değeri veya sürücünün ham hata mesajını içermez. Günlük yazılamasa da bilinen commit kaybolmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ApplyResult(UUID runId,ApplyOutcome outcome,boolean journalRecorded,String failureCode) {
    public ApplyResult {Objects.requireNonNull(runId);Objects.requireNonNull(outcome);Objects.requireNonNull(failureCode);}
}
