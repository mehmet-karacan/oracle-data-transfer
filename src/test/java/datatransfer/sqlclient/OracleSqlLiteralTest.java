package datatransfer.sqlclient;

import datatransfer.codec.EncodedValue;
import datatransfer.model.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer SQL ifadelerinde istemci komutu kaçışını ve destek sınırlarını sınar.
 * Gerçek Oracle değer karşılaştırması ayrı entegrasyon testindedir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class OracleSqlLiteralTest {
    @Test void textCannotInjectClientCommandsOrSubstitution() {
        var sql=new OracleSqlLiteral().render(value(OracleType.NVARCHAR2,"a';&secret\r\n/\nHOST x\n\\😀"),column(OracleType.NVARCHAR2,2000));
        assertTrue(sql.chars().allMatch(c->c>=32&&c<=126||c=='\n'));
        assertFalse(sql.contains("&"));assertFalse(sql.contains("HOST"));assertFalse(sql.contains(";"));
        assertTrue(sql.lines().noneMatch(line->line.strip().equals("/")));
        assertTrue(sql.lines().allMatch(line->line.length()<2000));
    }
    @Test void refusesLobTypesEvenWhenNull() {
        for(var type:new OracleType[]{OracleType.BLOB,OracleType.CLOB,OracleType.NCLOB})
            assertThrows(IllegalArgumentException.class,()->new OracleSqlLiteral().render(value(type,null),column(type,2000)));
    }
    @Test void refusesTargetPrecisionLossAndOversizedScalarBeforeBuildingScript() {
        var renderer=new OracleSqlLiteral();
        assertThrows(IllegalArgumentException.class,()->renderer.render(value(OracleType.VARCHAR2,"ab"),column(OracleType.VARCHAR2,1)));
        assertThrows(IllegalArgumentException.class,()->renderer.render(value(OracleType.NUMBER,"1.23"),new ColumnMetadata("C","NUMBER",null,22,3,1,0,null,true,1,false,false,false,null,null,false,null,null)));
        assertThrows(IllegalArgumentException.class,()->renderer.render(value(OracleType.NVARCHAR2,"a".repeat(32768)),column(OracleType.NVARCHAR2,50000)));
    }
    static EncodedValue value(OracleType type,String text){return new EncodedValue(type,text,null);}
    static ColumnMetadata column(OracleType type,int length){return new ColumnMetadata("C",type.name(),null,length,null,null,length,"C",true,1,false,false,false,null,null,false,null,null);}
}
