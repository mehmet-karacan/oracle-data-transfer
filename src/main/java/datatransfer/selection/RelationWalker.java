package datatransfer.selection;

import datatransfer.model.*;
import datatransfer.oracle.SelectionReadException;
import java.sql.SQLException;
import java.util.*;

/**
 * Yalnız verilen başlangıç kümesinden açık ilişki yolunu yürür.
 * Başka yolda seçilmiş kayıtlar bu yolun başlangıç kümesine eklenmez.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class RelationWalker {
    Map<SourceRowId,SelectedRow> walk(SelectionPlanner.Context context,Map<SourceRowId,SelectedRow> roots,List<Relation> path) throws SQLException {
        var frontier=roots;
        for(var relation:path) {
            var next=new LinkedHashMap<SourceRowId,SelectedRow>();
            var queried=new HashSet<List<OracleValue>>();
            for(var row:frontier.values()) {
                var tuple=relation.fromColumns().stream().map(row.traversalValues()::get).toList();
                if(tuple.stream().anyMatch(value->value.value()==null)||!queried.add(tuple))continue;
                var filters=new ArrayList<FilterPredicate>();
                for(int i=0;i<tuple.size();i++)filters.add(new FilterPredicate(relation.toColumns().get(i),FilterOperator.EQ,List.of(tuple.get(i))));
                var found=context.query(relation.to(),filters);
                if(relation.direction()==RelationDirection.CHILD_TO_PARENT&&found.size()!=1)
                    throw new SelectionReadException("İlişki için tek bir parent kaydı bulunamadı. Kısmi seçim kullanılamaz.",0);
                next.putAll(found);
            }
            frontier=next;
        }
        return frontier;
    }
}
