package datatransfer.oracle;

/**
 * JDBC Thin oturumunu şifreleme zorunluluğu ve açık transaction davranışıyla açar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class OracleConnector {
    private final CredentialProvider credentials;
    /** Parolayı bağlantı açılırken çözecek kaynağı alır. Ağ bağlantısı henüz kurulmaz. */
    public OracleConnector(CredentialProvider credentials) { this.credentials=java.util.Objects.requireNonNull(credentials); }
    /** Parolayı URL'ye yazmadan şifreli bağlantı açar. Hata mesajında sürücünün ham bağlantı metnini göstermez. */
    public OracleSession open(datatransfer.model.ConnectionProfile profile) throws java.sql.SQLException,java.io.IOException {
        char[] password=credentials.resolve(profile.credentialRef());
        if(password==null||password.length==0)throw new IllegalArgumentException("Oracle kimlik kaynağı boş parola döndürdü.");
        var properties=new java.util.Properties();
        java.sql.Connection connection=null;
        try {
            properties.setProperty("user",profile.username());
            properties.setProperty("password",new String(password));
            properties.setProperty("oracle.net.CONNECT_TIMEOUT","10000");
            properties.setProperty("oracle.jdbc.ReadTimeout","30000");
            String protocol;
            if(profile.transport()==datatransfer.model.OracleTransport.TCP){
                protocol="tcp";
                properties.setProperty("oracle.net.encryption_client","REQUIRED");
                properties.setProperty("oracle.net.encryption_types_client","(AES256)");
                properties.setProperty("oracle.net.crypto_checksum_client","REQUIRED");
                properties.setProperty("oracle.net.crypto_checksum_types_client","(SHA256)");
            } else {
                protocol="tcps";
                properties.setProperty("oracle.net.ssl_server_dn_match","true");
            }
            String url="jdbc:oracle:thin:@"+protocol+"://"+profile.host()+":"+profile.port()+"/"+profile.serviceName();
            connection=java.sql.DriverManager.getConnection(url,properties);
            connection.setAutoCommit(false);
            return new OracleSession(connection);
        } catch(java.sql.SQLException error){
            if(connection!=null)try{connection.close();}catch(java.sql.SQLException ignored){}
            throw new java.sql.SQLException("Oracle bağlantısı açılamadı. Oracle kodu: "+error.getErrorCode(),error.getSQLState(),error.getErrorCode());
        } finally { java.util.Arrays.fill(password,'\0');properties.clear(); }
    }
}
