package datatransfer.oracle;

import datatransfer.model.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer bağlantı adresine JDBC seçenekleri enjekte edilmesini sınar.
 * Bu testler bağlantı açmaz ve gerçek kimlik bilgisi kullanmaz.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class ConnectionProfileTest {
    @Test void rejectsInvalidPortAndConnectionStringInjection() {
        assertThrows(IllegalArgumentException.class,()->new ConnectionProfile("localhost",0,"test","tester","test",OracleTransport.TCP));
        assertThrows(IllegalArgumentException.class,()->new ConnectionProfile("localhost",1521,"test?option=false","tester","test",OracleTransport.TCP));
        assertThrows(IllegalArgumentException.class,()->new ConnectionProfile("localhost)(SECURITY=bad)",1521,"test","tester","test",OracleTransport.TCP));
    }
    @Test void requiresExplicitTransportAndCredentialReference() {
        assertThrows(IllegalArgumentException.class,()->new ConnectionProfile("localhost",1521,"test","tester","",OracleTransport.TCP));
        assertThrows(IllegalArgumentException.class,()->new ConnectionProfile("localhost",1521,"test","tester","test",null));
    }
}
