-- The nodes-served-by-id stage's own defect: a node this subgraph serves by its id over a
-- tenant-scoped table whose node id key does not carry the tenant column, so a decoded id names no
-- tenant to fetch from. Reported at the node's @table, which every node carries; the detail is the
-- tenant column. A stub, served by no id here, is not judged.
SELECT t.graph_name, t.source_name, t.source_line, t.source_column,
       'NODE_KEY_WITHOUT_TENANT_COLUMN' AS code, tc.column_name AS detail, 'nodes-served-by-id' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_node_served_by_id s
  JOIN graphitron_tenant_column tc
    ON tc.graph_name = s.graph_name AND tc.source_name = s.table_source_name
   AND tc.table_schema = s.table_schema AND tc.table_name = s.table_name
  JOIN graphql_directive_application t
    ON t.graph_name = s.graph_name AND t.coordinate = s.type_name
   AND t.directive_name = 'table' AND t.ordinal = 0
 WHERE s.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_node_keycolumn k
                    WHERE k.graph_name = s.graph_name AND k.type_name = s.type_name
                      AND k.column_name = tc.column_name))
