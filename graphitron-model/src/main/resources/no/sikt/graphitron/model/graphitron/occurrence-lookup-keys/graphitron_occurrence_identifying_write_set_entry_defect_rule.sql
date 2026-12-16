-- Identifying write set defect rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_entry_defect, for an update read against the columns just staged: what its input names
-- its row by, and what it sets.
-- A write written @mutation(multiRow: true) whose input covers no key, of a kind that does not match
-- rows by a filter, at the field, where each of its input fields binds something: an update sets the
-- columns of the rows its input names by a key, and a filter naming any number of rows is not one. The
-- detail is the kind. A delete matches every row its filter does.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_BY_FILTER_UNSUPPORTED' AS code, w.kind AS detail, 'occurrence-lookup-keys' AS stage
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1 AND w.kind = 'UPDATE' AND w.matches = 'MANY'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column c
                    WHERE c.graph_name = w.graph_name AND c.coordinate = w.coordinate AND c.role = 'KEY')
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
-- An update whose input covers a key and sets no column, at the field, where each of its input fields
-- binds something: every column it binds names the row, so there is nothing to write.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_SETS_NO_COLUMN', CAST(NULL AS VARCHAR), 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o ON o.graph_name = w.graph_name AND o.coordinate = w.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1 AND w.kind = 'UPDATE'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column c
                WHERE c.graph_name = w.graph_name AND c.coordinate = w.coordinate AND c.role = 'KEY')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column c
                    WHERE c.graph_name = w.graph_name AND c.coordinate = w.coordinate AND c.role = 'SET')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence u
                     JOIN graphitron_field uf ON uf.graph_name = u.graph_name AND uf.coordinate = u.element_coordinate
                     JOIN graphitron_type ut
                       ON ut.graph_name = uf.graph_name AND ut.type_name = uf.named_type AND ut.kind <> 'INPUT_OBJECT'
                    WHERE u.graph_name = w.graph_name AND u.field_coordinate = w.coordinate AND u.kind = 'INPUT_FIELD'
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding b
                                       WHERE b.graph_name = u.graph_name AND b.coordinate = u.coordinate))
UNION ALL
-- A node id of the written table's own node an update's input takes, some of whose key columns are the
-- key the input covers and some are not, at the input field: the id is the row's own, and setting the
-- columns outside the key would move the row rather than update it. An id covering the whole key and
-- more drops the rest instead.
SELECT DISTINCT w.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_SETS_PART_OF_OWN_ID', CAST(NULL AS VARCHAR), 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence_identifying_write_column k
    ON k.graph_name = w.graph_name AND k.coordinate = w.coordinate AND k.role = 'KEY'
  JOIN graphitron_occurrence_identifying_write_column s
    ON s.graph_name = k.graph_name AND s.coordinate = k.coordinate AND s.input_coordinate = k.input_coordinate
   AND s.role = 'SET'
  JOIN graphitron_occurrence o ON o.graph_name = k.graph_name AND o.coordinate = k.input_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1 AND w.kind = 'UPDATE'
   AND k.position IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried x
                    WHERE x.graph_name = k.graph_name AND x.coordinate = k.input_coordinate)
UNION ALL
-- A nullable node id of another table an update's input takes, carried back through one foreign key
-- whose columns are partly the key the input covers and partly not, that is the only input naming one
-- of those key columns, at the input field: its key half names the row, and a call leaving it out leaves
-- nothing to find the row by. Another input naming the column is one present on every call, or one
-- naming the whole key half of what it carries: a field bound to the column, a node id, or a reference
-- that is required or lies wholly in the key. The detail is the first such column.
SELECT w.graph_name, el.source_name, el.source_line, el.source_column,
       'OPTIONAL_INPUT_PINS_KEY', MIN(k.column_name), 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence_identifying_write_column k
    ON k.graph_name = w.graph_name AND k.coordinate = w.coordinate AND k.role = 'KEY'
  JOIN graphitron_occurrence o ON o.graph_name = k.graph_name AND o.coordinate = k.input_coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND NOT f.non_null
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE w.graph_name = ?1 AND w.kind = 'UPDATE'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried x
                WHERE x.graph_name = k.graph_name AND x.coordinate = k.input_coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column s
                WHERE s.graph_name = k.graph_name AND s.coordinate = k.coordinate
                  AND s.input_coordinate = k.input_coordinate AND s.role = 'SET')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column p
                     JOIN graphitron_occurrence po ON po.graph_name = p.graph_name AND po.coordinate = p.input_coordinate
                     JOIN graphitron_field pf ON pf.graph_name = po.graph_name AND pf.coordinate = po.element_coordinate
                    WHERE p.graph_name = k.graph_name AND p.coordinate = k.coordinate
                      AND p.column_name = k.column_name AND p.role = 'KEY'
                      AND p.input_coordinate <> k.input_coordinate
                      -- Another optional reference straddling the key pins nothing either.
                      AND NOT (NOT pf.non_null
                               AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried px
                                            WHERE px.graph_name = p.graph_name AND px.coordinate = p.input_coordinate)
                               AND EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column ps
                                            WHERE ps.graph_name = p.graph_name AND ps.coordinate = p.coordinate
                                              AND ps.input_coordinate = p.input_coordinate AND ps.role = 'SET')))
 GROUP BY w.graph_name, el.source_name, el.source_line, el.source_column
