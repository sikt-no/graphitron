-- The author's tier of a node's key columns, for a node graphitron_node_key_tier hands to it: the
-- columns its @node(keyColumns:) pins, in the order written. It answers only where every position resolves to exactly one column of the bound table, as
-- sql_column_spelling states a name's reach, its SQL name before its generated field name, so a misspelt or ambiguous entry leaves the whole key
-- unwritten rather than shipping a tuple with a hole; the anti-join against
-- graphitron_ast_node_keycolumn_entry is where the author is told.
SELECT a.graph_name,
       a.coordinate AS type_name,
       e.position,
       c.column_name,
       'SDL_PINNED' AS column_origin,
       b.table_source_name,
       b.table_schema,
       b.table_name,
       'COLUMN' AS source
  FROM graphitron_directive_application_authored a
  JOIN graphitron_ast_node_keycolumn_entry e
    ON e.graph_name = a.graph_name AND e.source_name = a.source_name
   AND e.application_line = a.source_line AND e.application_column = a.source_column
  JOIN graphitron_node_key_tier n
    ON n.graph_name = a.graph_name AND n.type_name = a.coordinate AND n.column_origin = 'SDL_PINNED'
  JOIN graphitron_tabletype b ON b.graph_name = a.graph_name AND b.type_name = a.coordinate
  JOIN sql_column_spelling c
    ON c.source_name = b.table_source_name AND c.table_schema = b.table_schema
   AND c.table_name = b.table_name AND c.spelling_upper = UPPER(e.column_ref) AND c.reach = 1
 WHERE a.graph_name = ?1 AND a.directive_name = 'node' AND a.ordinal = 0
   AND (SELECT COUNT(*)
          FROM graphitron_directive_application_authored wa
          JOIN graphitron_ast_node_keycolumn_entry we
            ON we.graph_name = wa.graph_name AND we.source_name = wa.source_name
           AND we.application_line = wa.source_line AND we.application_column = wa.source_column
         WHERE wa.graph_name = a.graph_name AND wa.coordinate = a.coordinate
           AND wa.directive_name = 'node' AND wa.ordinal = 0)
     = (SELECT COUNT(*)
          FROM graphitron_directive_application_authored ra
          JOIN graphitron_ast_node_keycolumn_entry re
            ON re.graph_name = ra.graph_name AND re.source_name = ra.source_name
           AND re.application_line = ra.source_line AND re.application_column = ra.source_column
          JOIN graphitron_tabletype rb ON rb.graph_name = ra.graph_name AND rb.type_name = ra.coordinate
         WHERE ra.graph_name = a.graph_name AND ra.coordinate = a.coordinate
           AND ra.directive_name = 'node' AND ra.ordinal = 0
           AND EXISTS (SELECT 1 FROM sql_column_spelling fc
                        WHERE fc.source_name = rb.table_source_name AND fc.table_schema = rb.table_schema
                          AND fc.table_name = rb.table_name AND fc.spelling_upper = UPPER(re.column_ref)
                          AND fc.reach = 1))
