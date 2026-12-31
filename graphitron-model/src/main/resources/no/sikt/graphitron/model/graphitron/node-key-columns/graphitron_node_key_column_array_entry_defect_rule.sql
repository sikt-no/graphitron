-- A node one of whose key columns holds an array, at its @node, or at its @table where it is a node by
-- implementing Node over a table publishing its key, and carries no @node: an id is decoded into the key's values
-- and matched against a row's, and Java compares two arrays by which array they are and not by what
-- they hold, so no id would find its row. The binding is a class name, an array's starting with a
-- bracket. The detail is the first such column by name.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       'NODE_KEY_COLUMN_ARRAY' AS code, MIN(k.column_name) AS detail, 'node-key-columns' AS stage
  FROM graphitron_node_keycolumn k
  JOIN sql_column c
    ON c.source_name = k.table_source_name AND c.table_schema = k.table_schema
   AND c.table_name = k.table_name AND c.column_name = k.column_name
  JOIN graphql_directive_application d
    ON d.graph_name = k.graph_name AND d.coordinate = k.type_name
   AND d.directive_name IN ('node', 'table') AND d.ordinal = 0
 WHERE k.graph_name = ?1 AND (LEFT(c.binding_type, 1) = '['
   AND (d.directive_name = 'node'
     OR NOT EXISTS (SELECT 1 FROM graphql_directive_application n
                     WHERE n.graph_name = d.graph_name AND n.coordinate = d.coordinate
                       AND n.directive_name = 'node')))
 GROUP BY d.graph_name, d.source_name, d.source_line, d.source_column
