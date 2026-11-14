package datatransfer.decision;

import datatransfer.model.*;
import datatransfer.codec.*;
import datatransfer.oracle.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle Data Transfer çevrimdışı bağımlılık eşlemesini Oracle CHAR karşılaştırması ve gerçek birleşik FK verisiyle karşılaştırır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
class DependencyGraphIT {
    @Test void matchesOracleCharJoinsAndCompositeUniqueReferences()throws Exception {
        try(var fixture=new OracleTestFixture()) {
            fixture.createTable("_GP","ID NUMBER PRIMARY KEY,CODE CHAR(8 CHAR) NOT NULL,PART NUMBER NOT NULL,UNIQUE(CODE,PART)");
            fixture.createTable("_GL","ID NUMBER PRIMARY KEY,PCODE CHAR(12 CHAR),PPART NUMBER");
            fixture.createTable("_GC","ID NUMBER PRIMARY KEY,PCODE CHAR(8 CHAR),PPART NUMBER,FOREIGN KEY(PCODE,PPART) REFERENCES "+fixture.qualified(fixture.table("_GP"))+"(CODE,PART)");
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_GP"))+" VALUES(1,'A',1)");
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_GL"))+" VALUES(10,'A',1)");
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_GC"))+" VALUES(20,'A',1)");
            fixture.execute("INSERT INTO "+fixture.qualified(fixture.table("_GC"))+" VALUES(21,'A',NULL)");fixture.connection().commit();
            var session=new OracleSession(fixture.connection());var inspector=new OracleMetadataReader();var tables=new ArrayList<TableProfile>();
            for(String suffix:List.of("_GP","_GL","_GC")) {
                var metadata=inspector.inspectTable(session,fixture.table(suffix)).orElseThrow();
                var columns=metadata.columns().values().stream().map(c->new ColumnRule(c.name(),new OracleCapabilities().supportedType(c).orElseThrow(),c.nullable(),true,false,false)).toList();
                tables.add(fixture.profileTable(suffix,List.of("ID"),columns));
            }
            var relation=new Relation("logical_children",fixture.table("_GP"),List.of("CODE","PART"),fixture.table("_GL"),List.of("PCODE","PPART"),RelationDirection.PARENT_TO_CHILD,RelationKind.LOGICAL);
            var roots=tables.stream().map(t->new RootSelection(t.table(),List.of(new FilterPredicate("ID",FilterOperator.GT,List.of(new OracleValue(OracleType.NUMBER,"0")))),List.<List<String>>of())).toList();
            var profile=new Profile(1,"graph-oracle",tables,roots,List.of(relation),TransferLimits.defaults());var metadata=inspector.inspect(session,profile);
            assertTrue(new OracleCapabilities().check(metadata,profile).supported());
            var values=new LinkedHashMap<SourceRowId,RowEnvelope>();var codec=new OracleValueCodec();
            for(var table:tables) {
                var columns=table.columns().stream().map(ColumnRule::name).toList();String projection=String.join(",",columns.stream().map(OracleIdentifier::quote).toList());
                try(var statement=fixture.connection().prepareStatement("SELECT "+projection+" FROM "+fixture.qualified(table.table())+" ORDER BY ID");var result=statement.executeQuery()) {
                    while(result.next()) {
                        var row=new LinkedHashMap<String,EncodedValue>();for(int i=0;i<columns.size();i++)row.put(columns.get(i),codec.encode(result,i+1,metadata.tables().get(table.table()).columns().get(columns.get(i))));
                        var id=new SourceRowId(SourceDatabaseIdentity.from(metadata.identity()),table.table(),new KeyTuple(List.of("ID"),List.of(new OracleValue(OracleType.NUMBER,row.get("ID").value()))));
                        values.put(id,new RowEnvelope(1,id,row));
                    }
                }
            }
            try(var statement=fixture.connection().prepareStatement("SELECT COUNT(*) FROM "+fixture.qualified(fixture.table("_GL"))+" C JOIN "+fixture.qualified(fixture.table("_GP"))+" P ON C.PCODE=P.CODE AND C.PPART=P.PART");var rows=statement.executeQuery()) {
                assertTrue(rows.next());assertEquals(1,rows.getInt(1));
            }
            var graph=DependencyGraph.build(profile,metadata,values);assertEquals(4,graph.rows().size());assertEquals(2,graph.edges().size());assertTrue(graph.problems().isEmpty());
            assertEquals(Set.of(RelationKind.LOGICAL,RelationKind.FOREIGN_KEY),graph.edges().stream().map(RowDependency::kind).collect(java.util.stream.Collectors.toSet()));
            for(var edge:graph.edges()){assertEquals("1",edge.parent().key().values().getFirst().value());assertEquals(List.of("CODE","PART"),edge.parentColumns());}
        }
    }
}
