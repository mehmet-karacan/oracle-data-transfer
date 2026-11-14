package datatransfer.decision;

/**
 * Oracle Data Transfer kaydı için operatörün seçebileceği yazma ve atlama kararlarını ayırır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public enum DecisionAction { SKIP_REUSE,SKIP_EXCLUDE,UPDATE,INSERT_NEW,INSERT_PRESERVE }
