package datatransfer.model;

/**
 * Parola taşımadan Oracle bağlantı adresini ve güvenli kimlik referansını tanımlar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record ConnectionProfile(String host,int port,String serviceName,String username,String credentialRef,OracleTransport transport) {
    public ConnectionProfile {
        if(host==null||!host.matches("[A-Za-z0-9.-]+|\\[[0-9a-fA-F:]+\\]")||port<1||port>65535
            ||serviceName==null||!serviceName.matches("[A-Za-z0-9_.-]{1,128}")||username==null||username.isBlank()
            ||credentialRef==null||!credentialRef.matches("[A-Za-z0-9._-]{1,128}")||transport==null) {
            throw new IllegalArgumentException("Oracle bağlantı adresi veya kimlik referansı geçersiz.");
        }
    }
}
