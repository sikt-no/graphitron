-- A scalar or enum occurrence that reads or binds a column, on each table its path lands on: the
-- @field(name:) where one is claimed and the element's own name otherwise, folded by case, the SQL
-- name before the generated one, and exactly one column answering. An occurrence claiming a node id
-- or an expression, or running a call or a pivot of its own, reads no column here, and neither does
-- an id: ID with no @field on a node or a type implementing Node, nor at an argument or input field
-- whose need reaches a node: such an id is the node's identity, and where its table also has a column
-- of the name the manual makes the collision an error rather than either reading. Nor does an
-- occurrence the node id rule already bound, which the stage writes first. Where a path lands is the
-- join path's table where one is walked, a written path's landing being stated there and not on the
-- need, and the need's own landing otherwise. Which column a spelling reaches, and how many, is
-- sql_column_spelling's, so this rule only joins it. The binding each row hangs under is written
-- first, from graphitron_occurrence_column_binding_rule, this query with the select list cut to the
-- binding's columns.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       c.table_schema || '.' || c.table_name AS bound,
       'COLUMN' AS kind,
       c.source_name AS table_source_name,
       c.table_schema,
       c.table_name,
       c.column_name,
       c.matched_by,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  LEFT JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  LEFT JOIN graphitron_argument a
    ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = o.graph_name AND t.type_name = COALESCE(f.named_type, a.named_type)
   AND t.kind IN ('SCALAR', 'ENUM')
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
   AND c.spelling_upper = UPPER(COALESCE(cl.named, o.name)) AND c.reach = 1
 WHERE o.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'EXPRESSION', 'VOUCHER'))
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name IN ('service', 'routine', 'pivot'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id ni
                    WHERE ni.graph_name = o.graph_name AND ni.coordinate = o.coordinate)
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
