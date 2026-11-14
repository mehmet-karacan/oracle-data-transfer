package datatransfer.archive;

import datatransfer.model.TableId;

/**
 * Oracle Data Transfer paketinde kaynak tablo başına beklenen tekil kayıt sayısını tutar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record TableCount(TableId table,long rows) {}
