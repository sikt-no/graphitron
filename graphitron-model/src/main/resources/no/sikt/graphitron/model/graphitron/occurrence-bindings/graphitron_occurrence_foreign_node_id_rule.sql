-- Each field occurrence that encodes another subgraph's node id, and the typeId it encodes under: an
-- output field claiming @nodeId(typeId:, keyColumns:), with no @reference, bound at the table its
-- parent's row is read from, where every keyColumns element names exactly one column of that table.
-- A key with an element that resolves to nothing would pack a different id, so the occurrence is
-- left unbound and the element is reported where it was written. The typeId is the claim's, which is
-- the typeId: the author wrote. The FOREIGN_NODE_ID binding each row hangs under is derived from
-- these rows once staged, and the key columns are written under them once both are merged.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       n.landing_schema || '.' || n.landing_table AS bound,
       'FOREIGN_NODE_ID' AS kind,
       cl.named AS type_id
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'FOREIGN_NODE_ID'
   -- Written beside typeName:, the two claims conflict and neither form is this one's to bind.
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = cl.graph_name AND x.coordinate = cl.coordinate
                      AND x.kind <> 'FOREIGN_NODE_ID')
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD' AND n.landing_table IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_ast_foreign_node_id_keycolumn_entry e
                WHERE e.graph_name = da.graph_name AND e.source_name = da.source_name
                  AND e.application_line = da.source_line AND e.application_column = da.source_column)
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_foreign_node_id_keycolumn_entry e
                    WHERE e.graph_name = da.graph_name AND e.source_name = da.source_name
                      AND e.application_line = da.source_line AND e.application_column = da.source_column
                      AND NOT EXISTS (SELECT 1 FROM sql_column_spelling c
                                       WHERE c.source_name = n.landing_source_name
                                         AND c.table_schema = n.landing_schema
                                         AND c.table_name = n.landing_table
                                         AND c.spelling_upper = UPPER(e.column_ref) AND c.reach = 1))
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name = 'reference')
