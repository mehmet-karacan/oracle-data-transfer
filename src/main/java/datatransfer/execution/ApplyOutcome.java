package datatransfer.execution;

/**
 * Oracle Data Transfer uygulamasında bilinen commit, rollback ve belirsiz bağlantı sonuçlarını ayırır.
 * NOT_STARTED çağıranın mevcut transaction işine dokunulmadığını belirtir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public enum ApplyOutcome { NOT_STARTED, COMMITTED, ROLLED_BACK, COMMIT_UNKNOWN, ROLLBACK_UNKNOWN }
