-- A scalar or enum occurrence that reads or binds a column, on each table its path lands on: the
-- element's slot (graphitron_element_slot) at position 0, folded by case, the SQL
-- name before the generated one, and exactly one column answering. An occurrence claiming a node id
-- or an expression, or running a call or a pivot of its own, reads no column here, and neither does
-- an id: ID with no @field on a node or a type implementing Node, nor at an argument or input field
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
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'EXPRESSION', 'VOUCHER'))
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name IN ('service', 'routine', 'pivot'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id ni
                    WHERE ni.graph_name = o.graph_name AND ni.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphql_directive_application d
                       ON d.graph_name = po.graph_name AND d.coordinate = po.element_coordinate
                      AND d.directive_name = 'construct'
                    WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate)
   AND NOT (cl.named IS NULL AND o.kind = 'FIELD' AND o.name = 'id' AND f.named_type = 'ID'
            AND (EXISTS (SELECT 1 FROM graphql_implements_interface ii
                          WHERE ii.graph_name = f.graph_name AND ii.type_name = f.type_name
                            AND ii.interface_name = 'Node')
                 OR EXISTS (SELECT 1 FROM graphitron_node nd
                             WHERE nd.graph_name = f.graph_name AND nd.type_name = f.type_name)))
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
-- A field under a @construct reading a column slot: the column the pair filling its slot names, as
-- graphitron_construct_slot pairs them, a one-name path looked up in the parent's row, on the table
-- the parent's row is read from, where its need lands. A field writing a path of its own reads no slot
-- and has no pairing; a foreign node id's key slots are the foreign node id rules'.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       c.table_schema || '.' || c.table_name,
       'COLUMN',
       c.source_name,
       c.table_schema,
       c.table_name,
       c.column_name,
       c.matched_by
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence po
    ON po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
  JOIN graphitron_construct_slot cs
    ON cs.graph_name = po.graph_name AND cs.coordinate = po.element_coordinate
   AND cs.element_coordinate = o.element_coordinate AND cs.position = 0
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = cs.graph_name AND p.coordinate = cs.coordinate
   AND p.directive_name = cs.directive_name AND p.ordinal = cs.ordinal AND p.owner = cs.owner
   AND p.target_kind = cs.target_kind AND p.target_name = cs.target_name
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
  JOIN sql_column_spelling c
    ON c.source_name = n.landing_source_name AND c.table_schema = n.landing_schema
   AND c.table_name = n.landing_table
   AND c.spelling_upper = UPPER(p.path_head) AND c.reach = 1
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD' AND p.context = 'ROW' AND p.path_segments = 1
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind = 'FOREIGN_NODE_ID'))
