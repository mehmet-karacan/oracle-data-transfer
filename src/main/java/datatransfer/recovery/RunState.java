package datatransfer.recovery;

/**
 * Oracle Data Transfer aktarımının gözlenen aşamasını taşır. WRITTEN eşlemesi commit durumu yerine geçmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public enum RunState { EXPORTED, VERIFIED, PREVIEWED, DECIDED, APPLYING, READY_TO_COMMIT, COMMITTED, ROLLED_BACK, COMMIT_UNKNOWN }
