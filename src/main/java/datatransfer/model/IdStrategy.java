package datatransfer.model;


/**
 * Hedef anahtar üretimi için strateji ve varsa mevcut sequence referansını tutar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record IdStrategy(IdStrategyType type, TableId sequence) {}

