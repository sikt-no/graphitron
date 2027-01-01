-- Handed lookup rule: a field occurrence with an argument written @lookupKey whose own rows are the
-- records its parent hands over, those of a member of its object, or the ones a producer handed back where
-- the field re-reads them as a list. The records decide the positions, so a request's keys have none to
-- answer. The data field of a write is judged as one, whatever is written on it.
SELECT k.graph_name, k.coordinate, k.key_source_name AS table_source_name, k.key_schema AS table_schema,
       k.key_table AS table_name
  FROM graphitron_occurrence_source_key k
 WHERE k.graph_name = ?1 AND (k.read = 'ACCESSOR' OR k.arity = 'MANY')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence a
                 JOIN graphql_directive_application da
                   ON da.graph_name = a.graph_name AND da.coordinate = a.element_coordinate
                  AND da.directive_name = 'lookupKey'
                WHERE a.graph_name = k.graph_name AND a.parent_coordinate = k.coordinate
                  AND a.kind = 'FIELD_ARGUMENT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence o
                     JOIN graphitron_occurrence_producer w
                       ON w.graph_name = o.graph_name AND w.coordinate = o.parent_coordinate
                      AND w.kind IN ('INSERT', 'UPDATE', 'DELETE')
                    WHERE o.graph_name = k.graph_name AND o.coordinate = k.coordinate)
