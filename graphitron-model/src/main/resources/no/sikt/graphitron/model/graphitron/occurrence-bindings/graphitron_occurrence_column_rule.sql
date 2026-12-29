-- A scalar or enum occurrence that reads or binds a column, on each table its path lands on: the
-- element's slot (graphitron_element_slot) at position 0, folded by case, the SQL
-- name before the generated one, and exactly one column answering. An occurrence claiming a node id
-- or an expression, or running a call or a pivot of its own, reads no column here, nor does a slot
-- under a pivot, which reads an aggregate whatever column is named as it is, and neither does
-- a field that is its node's own id by convention (graphitron_node_own_id_field), nor at an argument or input field
-- whose need reaches a node: such an id is the node's identity, and where its table also has a column
-- of the name the manual makes the collision an error rather than either reading. Nor does an
-- occurrence the node id rule already bound, which the stage writes first. Where a path lands is the
-- join path's table where one is walked, a written path's landing being stated there and not on the
-- need, and the need's own landing otherwise. Which column a spelling reaches, and how many, is
-- sql_column_spelling's, so this rule only joins it. The binding each row hangs under is derived
-- from these rows once staged. Under a @construct the mapping says what fills each slot, the arm
-- below, and closes the scope: no field there binds a parent column by its own slot's spelling.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       c.table_schema || '.' || c.table_name AS bound,
       'COLUMN' AS kind,
       c.source_name AS table_source_name,
       c.table_schema,
       c.table_name,
       c.column_name,
       c.matched_by
  FROM graphitron_occurrence o
  LEFT JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  LEFT JOIN graphitron_argument a
    ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  -- The spelling the element reads by, which only a scalar or enum element has at position 0.
  JOIN graphitron_element_slot s
    ON s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate AND s.position = 0
  LEFT JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'COLUMN'
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = n.graph_name AND jp.coordinate = n.coordinate
   AND jp.target_type = n.target_type
  -- Exactly one column answering, by the catalog's own precedence, stated once in sql_column_spelling.
  JOIN sql_column_spelling c
    ON c.source_name = COALESCE(jp.target_source_name, n.landing_source_name) AND c.table_schema = COALESCE(jp.target_schema, n.landing_schema)
   AND c.table_name = COALESCE(jp.target_table, n.landing_table)
   AND c.spelling_upper = UPPER(s.spelling) AND c.reach = 1
 WHERE o.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'EXPRESSION', 'VOUCHER', 'PIVOT'))
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name IN ('service', 'routine'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id ni
                    WHERE ni.graph_name = o.graph_name AND ni.coordinate = o.coordinate)
   AND NOT (o.kind = 'FIELD'
            AND EXISTS (SELECT 1 FROM graphitron_occurrence po
                          JOIN graphitron_binding_claim x
                            ON x.graph_name = po.graph_name AND x.coordinate = po.element_coordinate
                           AND x.kind = 'PIVOT'
                         WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphql_directive_application d
                       ON d.graph_name = po.graph_name AND d.coordinate = po.element_coordinate
                      AND d.directive_name = 'construct'
                    WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate)
   AND NOT (o.kind = 'FIELD'
            AND EXISTS (SELECT 1 FROM graphitron_node_own_id_field oi
                         WHERE oi.graph_name = o.graph_name AND oi.coordinate = o.element_coordinate))
   AND NOT (cl.named IS NULL AND o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT') AND o.name = 'id'
            AND COALESCE(f.named_type, a.named_type) = 'ID'
            AND EXISTS (SELECT 1 FROM graphitron_path_need_table pn
                          LEFT JOIN graphitron_join_path jp
                            ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
                           AND jp.target_type = pn.target_type
                         WHERE pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate
                           AND COALESCE(jp.target_table, pn.landing_table) IS NOT NULL
                           AND (EXISTS (SELECT 1 FROM graphitron_node tn
                                         WHERE tn.graph_name = pn.graph_name
                                           AND tn.type_name = pn.target_type)
                                OR EXISTS (SELECT 1 FROM graphitron_node_table nt
                                            WHERE nt.graph_name = pn.graph_name
                                              AND nt.table_source_name = COALESCE(jp.target_source_name, pn.landing_source_name)
                                              AND nt.table_schema = COALESCE(jp.target_schema, pn.landing_schema)
                                              AND nt.table_name = COALESCE(jp.target_table, pn.landing_table)
                                              AND nt.node_count = 1)))))
UNION ALL
-- A field under a @construct reading a column slot: the column filling its slot in the row the
-- construct occurrence is read from, as graphitron_construct_slot_column states it, on the table its
-- need lands on. A field writing a path
-- of its own reads no slot and has no pairing; a foreign node id's key slots are the foreign node id
-- rules', and a constructed node's own id binds no column, its key slots filled straight from the
-- pairs (graphitron_occurrence_slot_fill_column). Nor does a slot under a field that is a @pivot too,
-- which is CLAIMS_CONFLICT.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       lc.table_schema || '.' || lc.table_name,
       'COLUMN',
       lc.table_source_name,
       lc.table_schema,
       lc.table_name,
       lc.column_name,
       lc.matched_by
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence po
    ON po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
  JOIN graphitron_construct_slot_column lc
    ON lc.graph_name = po.graph_name AND lc.call_coordinate = po.coordinate
   AND lc.element_coordinate = o.element_coordinate AND lc.position = 0
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
   AND n.landing_source_name = lc.table_source_name AND n.landing_schema = lc.table_schema
   AND n.landing_table = lc.table_name
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind = 'FOREIGN_NODE_ID')
   AND NOT EXISTS (SELECT 1 FROM graphitron_constructed_node_id ci
                    WHERE ci.graph_name = o.graph_name AND ci.coordinate = o.element_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = po.graph_name AND x.coordinate = po.element_coordinate
                      AND x.kind = 'PIVOT'))
