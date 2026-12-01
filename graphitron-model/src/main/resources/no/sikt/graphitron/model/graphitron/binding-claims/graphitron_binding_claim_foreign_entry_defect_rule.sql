-- The binding-claims stage's defects of a @nodeId written in its foreign form, typeId: and
-- keyColumns:, the id of a node another subgraph owns: a family of their own beside the stage's
-- other node id defects, each judging the entry and the claims the stage has just written.
-- A foreign form written in part: a typeId: with no keyColumns: has nothing to encode, and
-- keyColumns: with no typeId: names no node to encode for. Reported at the @nodeId, the detail which.
-- Either beside typeName: is the conflict of the two claims, not this.
SELECT n.graph_name, n.source_name, n.source_line, n.source_column,
       'NODE_ID_FOREIGN_ARGUMENTS_UNPAIRED' AS code, 'typeId without keyColumns' AS detail,
       'binding-claims' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_foreign_node_id_entry n
 WHERE n.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_ast_foreign_node_id_keycolumn_entry e
                    WHERE e.graph_name = n.graph_name AND e.source_name = n.source_name
                      AND e.application_line = n.source_line AND e.application_column = n.source_column))
UNION ALL
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_FOREIGN_ARGUMENTS_UNPAIRED' AS code, 'keyColumns without typeId' AS detail,
       'binding-claims' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_directive_application da
  JOIN graphql_ast_applied_argument_entry ar
    ON ar.graph_name = da.graph_name AND ar.source_name = da.source_name
   AND ar.parent_line = da.source_line AND ar.parent_column = da.source_column
   AND ar.name = 'keyColumns'
 WHERE da.graph_name = ?1 AND (da.directive_name = 'nodeId' AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_foreign_node_id_entry n
                    WHERE n.graph_name = da.graph_name AND n.source_name = da.source_name
                      AND n.source_line = da.source_line AND n.source_column = da.source_column))
UNION ALL
-- A foreign typeId: that a node of this subgraph carries: the id is then this subgraph's own, which
-- typeName: encodes from the node's key, and two spellings of one id could disagree. Reported at the
-- @nodeId, the detail the node type carrying it.
SELECT cl.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_FOREIGN_TYPE_ID_LOCAL' AS code, MIN(nd.type_name) AS detail,
       'binding-claims' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  JOIN graphitron_node nd
    ON nd.graph_name = cl.graph_name AND nd.type_id = cl.named
 WHERE cl.graph_name = ?1 AND (cl.kind = 'FOREIGN_NODE_ID' AND da.source_line IS NOT NULL)
 GROUP BY cl.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- A foreign typeId: anywhere but an output field of a @table type reading its own row: an argument
-- or input field would decode another subgraph's id, which nothing here does, and a field of a type
-- bound to no table, or one following a @reference path, has no row of its own to read the key
-- from. Reported at the @nodeId, the detail which.
SELECT cl.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_FOREIGN_NOT_ROW_FIELD' AS code,
       CASE WHEN e.element_kind <> 'FIELD' THEN 'not an output field'
            WHEN r.coordinate IS NOT NULL THEN 'beside @reference'
            ELSE 'not on a @table type' END AS detail,
       'binding-claims' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  JOIN graphitron_element e
    ON e.graph_name = cl.graph_name AND e.coordinate = cl.coordinate
  LEFT JOIN graphitron_field f
    ON f.graph_name = cl.graph_name AND f.coordinate = cl.coordinate
  LEFT JOIN graphitron_tabletype tt
    ON tt.graph_name = f.graph_name AND tt.type_name = f.type_name
  LEFT JOIN graphitron_directive_application r
    ON r.graph_name = cl.graph_name AND r.coordinate = cl.coordinate
   AND r.directive_name = 'reference' AND r.ordinal = 0
 WHERE cl.graph_name = ?1 AND (cl.kind = 'FOREIGN_NODE_ID' AND da.source_line IS NOT NULL
   AND (e.element_kind <> 'FIELD' OR r.coordinate IS NOT NULL OR tt.type_name IS NULL))
