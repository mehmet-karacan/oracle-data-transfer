package datatransfer.oracle;

import datatransfer.model.TableId;
import datatransfer.model.OracleIdentifier;
import datatransfer.profile.ValidationIssue;
import datatransfer.profile.ValidationResult;
import java.sql.SQLException;
import java.util.*;

/**
 * Oracle Data Transfer INSERT hedeflerinde boş heap tablonun ertelenmiş segment engelini salt okunur bulur.
 * Segment ayırmaz ve transaction başlatmaz. Bölümlü tabloların yönlendirmesi ve interval oluşturma bu kontrolün kapsamı dışındadır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleSegmentReadiness {
    /** Segmenti bulunmayan heap veya görünmeyen tablo için açık engel verir. Bütün Oracle yazma koşullarının kabulü değildir. */
    public ValidationResult inspect(OracleSession session,Collection<TableId> insertTargets)throws SQLException {
        Objects.requireNonNull(session);Objects.requireNonNull(insertTargets);var issues=new ArrayList<ValidationIssue>();
        var ordered=insertTargets.stream().distinct().sorted(Comparator.comparing(TableId::owner).thenComparing(TableId::name)).toList();
        for(var table:ordered) {
            if(!OracleIdentifier.valid(table.owner())||!OracleIdentifier.valid(table.name()))throw new IllegalArgumentException("Segment kontrolü tablo adı geçersiz.");
            try(var query=session.connection().prepareStatement("SELECT PARTITIONED,SEGMENT_CREATED FROM ALL_TABLES WHERE OWNER=? AND TABLE_NAME=?")) {
                query.setString(1,table.owner());query.setString(2,table.name());query.setQueryTimeout(30);
                try(var rows=query.executeQuery()) {
                    if(!rows.next()){issues.add(new ValidationIssue("TARGET_STORAGE_METADATA_MISSING","$.tables","Hedef tablonun segment bilgisi görünmüyor."));continue;}
                    String partitioned=rows.getString(1),segment=rows.getString(2);
                    if("NO".equals(partitioned)&&"NO".equals(segment))issues.add(new ValidationIssue("TARGET_SEGMENT_NOT_READY","$.tables",
                        "Hedef heap tablonun segmenti henüz oluşmamış. SERIALIZABLE aktarım öncesinde ortam sahibi segment hazırlığını değerlendirmelidir: "+table.owner()+"."+table.name()));
                    else if(!"YES".equals(partitioned)&&!"NO".equals(partitioned)||"NO".equals(partitioned)&&!"YES".equals(segment))
                        issues.add(new ValidationIssue("TARGET_STORAGE_METADATA_MISSING","$.tables","Hedef segment bilgisi bu tablo için doğrulanamadı."));
                    if(rows.next())throw new SQLException("Hedef segment bilgisi tekil değil.");
                }
            }catch(SQLException error){throw new SQLException("Hedef segment kontrolü başarısız. Oracle kodu: "+error.getErrorCode(),error.getSQLState(),error.getErrorCode());}
        }
        return new ValidationResult(issues);
    }
}
