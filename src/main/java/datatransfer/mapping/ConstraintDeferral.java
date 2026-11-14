package datatransfer.mapping;

import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.conflict.PreviewHashes;
import java.sql.*;
import java.io.IOException;
import java.util.*;

/**
 * Oracle Data Transfer kayıt döngülerinin mevcut FK'larını yalnız verilen transaction içinde erteler.
 * Constraint kapatmaz, DDL veya commit çalıştırmaz. Son kontrolde aynı FK'ları IMMEDIATE yapar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ConstraintDeferral {
    private final OracleSession session;
    private final OrderedOperations order;
    private boolean deferred,validated;
    /** Desteklenen döngü sırasını ve çağıranın yönettiği oturumu alır. */
    public ConstraintDeferral(OracleSession session,OrderedOperations order){this.session=Objects.requireNonNull(session);this.order=Objects.requireNonNull(order);}
    /** Canlı hedefi doğrular ve yalnız planın istediği FK'ları DEFERRED yapar. */
    public void defer()throws SQLException,IOException {
        if(validated)throw new IllegalStateException("Doğrulanmış döngü yeniden ertelenemez.");if(deferred)return;
        var current=new OracleMetadataReader().inspect(session,order.plan().profile(),MetadataSide.TARGET);
        if(!new PreviewHashes().metadata(current).equals(order.plan().preview().metadataHash()))throw new IllegalArgumentException("Constraint erteleme öncesinde hedef değişti.");
        change("DEFERRED");deferred=true;
    }
    /** Ertelenen FK'ları commit öncesinde kontrol eder. Hata bütün aktarımın geri alınmasını gerektirir. */
    public void validate()throws SQLException {
        if(!deferred&&!order.deferredConstraints().isEmpty())throw new IllegalStateException("Constraint erteleme henüz başlatılmadı.");change("IMMEDIATE");validated=true;
    }
    private void change(String mode)throws SQLException {
        if(session.connection().getAutoCommit())throw new IllegalArgumentException("Constraint erteleme autocommit kapalı oturum gerektirir.");
        var constraints=order.deferredConstraints().stream().sorted(Comparator.comparing((ConstraintRef c)->c.table().owner()).thenComparing(ConstraintRef::name)).toList();
        for(var constraint:constraints) {
            String sql="SET CONSTRAINTS "+OracleIdentifier.quote(constraint.table().owner())+"."+OracleIdentifier.quote(constraint.name())+" "+mode;
            try(var statement=session.connection().prepareStatement(sql)){statement.setQueryTimeout(30);statement.execute();}
            catch(SQLException error){throw new SQLException("Döngü FK kontrolü başarısız. Oracle kodu: "+error.getErrorCode(),error.getSQLState(),error.getErrorCode());}
        }
    }
}
