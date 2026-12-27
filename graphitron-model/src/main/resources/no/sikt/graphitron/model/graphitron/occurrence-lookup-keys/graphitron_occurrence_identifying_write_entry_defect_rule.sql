-- Identifying write defect rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_entry_defect, for a delete or an update read against the key, the columns and the overlaps
-- just staged.
-- A delete or an update whose input covers no key of the written table, at the field, where each of its
-- input fields binds something: without @mutation(multiRow: true) a filter that is no key could delete
-- or set more rows than the input names. An update written multiRow is
-- graphitron_occurrence_identifying_write_set_entry_defect_rule's.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_INPUT_COVERS_NO_KEY' AS code, CAST(NULL AS VARCHAR) AS detail, 'occurrence-lookup-keys' AS stage
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1 AND w.kind IN ('UPDATE', 'DELETE') AND w.matches = 'ONE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_key k
                    WHERE k.graph_name = w.graph_name AND k.coordinate = w.coordinate)
   -- Every leaf of the input binds something: an input field binding nothing has a defect of its own,
   -- and what it would have bound is unknown.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence u
                     JOIN graphitron_field uf ON uf.graph_name = u.graph_name AND uf.coordinate = u.element_coordinate
                     JOIN graphitron_type ut
                       ON ut.graph_name = uf.graph_name AND ut.type_name = uf.named_type AND ut.kind <> 'INPUT_OBJECT'
                    WHERE u.graph_name = w.graph_name AND u.field_coordinate = w.coordinate AND u.kind = 'INPUT_FIELD'
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding b
                                       WHERE b.graph_name = u.graph_name AND b.coordinate = u.coordinate))
UNION ALL
-- A delete with @mutation(multiRow: true) whose input covers no key, asking with
-- @mutation(failOnMissing: true) to fail on a key that matches no row, at the field: it names no key.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'FAIL_ON_MISSING_WITHOUT_KEY', CAST(NULL AS VARCHAR), 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphitron_field fd ON fd.graph_name = o.graph_name AND fd.coordinate = o.element_coordinate
  JOIN graphitron_producer_write pw
    ON pw.graph_name = fd.graph_name AND pw.type_name = fd.type_name AND pw.field_name = fd.field_name
  JOIN graphitron_ast_mutation_entry m
    ON m.graph_name = pw.graph_name AND m.source_name = pw.source_name
   AND m.source_line = pw.source_line AND m.source_column = pw.source_column
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1 AND w.kind = 'DELETE' AND w.matches = 'MANY' AND m.fail_on_missing
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_key k
                    WHERE k.graph_name = w.graph_name AND k.coordinate = w.coordinate)
UNION ALL
-- A delete whose input covers a key, without @mutation(failOnMissing: true), whose key matching no row
-- has no answer, at the field, the detail saying why: UNIQUE_KEY, the input covers a unique key and
-- not the primary key, which a row that is not there cannot be turned into; FILTER, a column no node
-- id of the written table's own node encodes is filtered on beside the primary key, so a row the
-- filter spares would be answered as deleted, where a plain field binding a column such an id encodes
-- agrees with the id and narrows nothing; ID_COLUMNS, an id the write hands encodes a column
-- beyond the primary key that no node id of the input carries, so nothing says what the missing row's
-- id would have encoded.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'MISSING_ROW_UNANSWERABLE',
       CASE WHEN EXISTS (SELECT 1 FROM sql_constraint pk
                           JOIN sql_constraint_column pc
                             ON pc.source_name = pk.source_name AND pc.table_schema = pk.table_schema
                            AND pc.table_name = pk.table_name AND pc.constraint_name = pk.constraint_name
                          WHERE pk.source_name = w.table_source_name AND pk.table_schema = w.table_schema
                            AND pk.table_name = w.table_name AND pk.constraint_type = 'PRIMARY KEY'
                            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column c
                                             WHERE c.graph_name = w.graph_name AND c.coordinate = w.coordinate
                                               AND c.column_name = pc.column_name AND c.role = 'KEY'))
              OR NOT EXISTS (SELECT 1 FROM sql_constraint pk
                              WHERE pk.source_name = w.table_source_name AND pk.table_schema = w.table_schema
                                AND pk.table_name = w.table_name AND pk.constraint_type = 'PRIMARY KEY')
            THEN 'UNIQUE_KEY'
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column f
                          WHERE f.graph_name = w.graph_name AND f.coordinate = w.coordinate AND f.role = 'FILTER'
                            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column e
                                             WHERE e.graph_name = f.graph_name AND e.coordinate = f.coordinate
                                               AND e.column_name = f.column_name AND e.position IS NOT NULL
                                               AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried x
                                                                WHERE x.graph_name = e.graph_name
                                                                  AND x.coordinate = e.input_coordinate)))
            THEN 'FILTER'
            ELSE 'ID_COLUMNS' END,
       'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1 AND w.kind = 'DELETE'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_key k
                WHERE k.graph_name = w.graph_name AND k.coordinate = w.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write iw
                    WHERE iw.graph_name = w.graph_name AND iw.coordinate = w.coordinate)
UNION ALL
-- A list-typed input field binding a column of the table a delete or an update writes, at the input
-- field: such a write names its rows one input object at a time, and a list of values for one column
-- inside one object is read as neither a key nor a value to set yet. A list of input objects under the
-- argument is GROUPING_LIST's.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_INPUT_LIST_UNSUPPORTED', CAST(NULL AS VARCHAR), 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.field_coordinate = w.coordinate AND o.kind = 'INPUT_FIELD'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND f.is_list
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind <> 'INPUT_OBJECT'
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1 AND w.kind IN ('UPDATE', 'DELETE')
UNION ALL
-- An id a write hands, on its own field or a field of the object it returns, that the node id
-- decisions place on a node of another table than the one it writes, at that field: an id a write
-- hands is encoded off the rows it wrote, which carry no other table's key.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_ID_OF_ANOTHER_TABLE', t.table_name, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphitron_occurrence_node_id_type_over_table t ON t.graph_name = o.graph_name AND t.coordinate = o.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1
   AND NOT (t.table_source_name = w.table_source_name AND t.table_schema = w.table_schema
            AND t.table_name = w.table_name)
   -- An id of several node types decodes by each member's key and is no one table's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_several_types s
                    WHERE s.graph_name = t.graph_name AND s.coordinate = t.coordinate)
UNION ALL
-- and on a field of the object the write returns.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_ID_OF_ANOTHER_TABLE', t.table_name, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.parent_coordinate = w.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_occurrence_node_id_type_over_table t ON t.graph_name = o.graph_name AND t.coordinate = o.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1
   AND NOT (t.table_source_name = w.table_source_name AND t.table_schema = w.table_schema
            AND t.table_name = w.table_name)
   -- An id of several node types decodes by each member's key and is no one table's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_several_types s
                    WHERE s.graph_name = t.graph_name AND s.coordinate = t.coordinate)
