-- Which node type each occurrence's id belongs to, by the rule that decided it, and that node's key
-- columns. A written typeName: decides at every site. An argument's or input field's bare @nodeId
-- that a @service takes as a table's generated record takes the one node over that table. Otherwise
-- it, and an id: ID named for its target, take the node each of its needs reaches: the need's target
-- where that is a node, else the one node over the table the need lands on. A @reference field's
-- inference reads where its path lands, which a written path does not know until its steps say.
-- A slot whose needs reach several nodes decides only for a bare @nodeId on an argument, one node
-- per table; anywhere else which node the id names is the defect's.
-- The arms of its union are bracketed as a balanced tree, about log2 n deep rather than one level
-- an arm: its stage writes the node ids from it in one statement, and H2 keeps a parsed copy of a union at every level of its nesting.
(
(
-- One arm per rule, each joining the node's key columns itself and filtering by the graph, none
-- wrapped in a WITH.
-- @nodeId(typeName:) naming a node.
SELECT o.graph_name,
       o.coordinate,
       k.table_schema || '.' || k.table_name AS bound,
       k.position,
       'NODE_ID' AS kind,
       'EXPLICIT_TYPE_NAME' AS basis,
       cl.named AS node_type_name,
       k.table_source_name,
       k.table_schema,
       k.table_name,
       k.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'NODE_ID'
  JOIN graphitron_node n
    ON n.graph_name = cl.graph_name AND n.type_name = cl.named
  JOIN graphitron_node_keycolumn k
    ON k.graph_name = n.graph_name AND k.type_name = n.type_name
 WHERE o.graph_name = ?1
UNION ALL
-- @nodeId(typeName:) naming an interface or union that is no node itself: each member that is,
-- alone on its table among the members.
SELECT o.graph_name,
       o.coordinate,
       k.table_schema || '.' || k.table_name AS bound,
       k.position,
       'NODE_ID' AS kind,
       'EXPLICIT_TYPE_NAME' AS basis,
       m.member_type_name AS node_type_name,
       k.table_source_name,
       k.table_schema,
       k.table_name,
       k.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim_container kc
    ON kc.graph_name = o.graph_name AND kc.coordinate = o.element_coordinate
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = kc.graph_name AND cl.coordinate = kc.coordinate AND cl.kind = kc.kind
   AND cl.claimer = kc.claimer
  JOIN graphitron_type_member m
    ON m.graph_name = cl.graph_name AND m.container_name = cl.named
  JOIN graphitron_tabletype bt
    ON bt.graph_name = m.graph_name AND bt.type_name = m.member_type_name
  JOIN graphitron_node n
    ON n.graph_name = m.graph_name AND n.type_name = m.member_type_name
  JOIN graphitron_node_keycolumn k
    ON k.graph_name = n.graph_name AND k.type_name = n.type_name
 WHERE o.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_type_member m2
                     JOIN graphitron_tabletype bt2
                       ON bt2.graph_name = m2.graph_name AND bt2.type_name = m2.member_type_name
                     JOIN graphitron_node n2
                       ON n2.graph_name = m2.graph_name AND n2.type_name = m2.member_type_name
                    WHERE m2.graph_name = m.graph_name AND m2.container_name = m.container_name
                      AND m2.member_type_name <> m.member_type_name
                      AND bt2.table_source_name = bt.table_source_name
                      AND bt2.table_schema = bt.table_schema AND bt2.table_name = bt.table_name))
)
UNION ALL
(
-- A bare @nodeId on an output field with no @reference: its declaring type, a node.
SELECT o.graph_name,
       o.coordinate,
       k.table_schema || '.' || k.table_name AS bound,
       k.position,
       'NODE_ID' AS kind,
       'CONTAINING_NODE_TYPE' AS basis,
       f.type_name AS node_type_name,
       k.table_source_name,
       k.table_schema,
       k.table_name,
       k.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'NODE_ID' AND cl.named IS NULL
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_node_keycolumn k
    ON k.graph_name = f.graph_name AND k.type_name = f.type_name
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name = 'reference'))
UNION ALL
(
-- A bare @nodeId on an output field with a @reference: the one node over the table it lands on.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       k.table_schema || '.' || k.table_name AS bound,
       k.position,
       'NODE_ID' AS kind,
       'TARGET_TABLE_NODE_TYPE' AS basis,
       k.type_name AS node_type_name,
       k.table_source_name,
       k.table_schema,
       k.table_name,
       k.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'NODE_ID' AND cl.named IS NULL
  JOIN graphitron_path_need_table pn
    ON pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
   AND jp.target_type = pn.target_type
  JOIN graphitron_node_keycolumn k
    ON k.graph_name = pn.graph_name AND COALESCE(jp.target_table, pn.landing_table) IS NOT NULL
   AND k.type_name = (SELECT nt.node_type_name FROM graphitron_node_table nt WHERE nt.graph_name = pn.graph_name AND nt.table_source_name = COALESCE(jp.target_source_name, pn.landing_source_name)
                         AND nt.table_schema = COALESCE(jp.target_schema, pn.landing_schema) AND nt.table_name = COALESCE(jp.target_table, pn.landing_table))
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD'
   AND EXISTS (SELECT 1 FROM graphql_directive_application d
                WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                  AND d.directive_name = 'reference'))
UNION ALL
-- A node type's own id: ID with neither @nodeId nor @field written, where its table has no column
-- of that name: the manual makes that collision an error, the SDL not having said which is meant.
SELECT o.graph_name,
       o.coordinate,
       k.table_schema || '.' || k.table_name AS bound,
       k.position,
       'NODE_ID' AS kind,
       'OWN_ID_FIELD' AS basis,
       f.type_name AS node_type_name,
       k.table_source_name,
       k.table_schema,
       k.table_name,
       k.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_node_keycolumn k
    ON k.graph_name = f.graph_name AND k.type_name = f.type_name
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD' AND o.name = 'id' AND f.named_type = 'ID'
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'COLUMN'))
   AND NOT EXISTS (SELECT 1 FROM sql_column c
                    WHERE c.source_name = k.table_source_name AND c.table_schema = k.table_schema
                      AND c.table_name = k.table_name
                      AND (c.column_name_upper = 'ID' OR c.jooq_name_upper = 'ID')))
)
)
)
UNION ALL
(
(
-- An argument's or input field's bare @nodeId: the node its need reaches, the need's target where
-- that is a node, else the one node over the table it lands on. A slot with several needs decides
-- where they all reach that one node, as the generator reads a nested input whose participants
-- agree, and for an argument, which the manual lets stand for any implementation, one node per
-- table its needs land on.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       k.table_schema || '.' || k.table_name AS bound,
       k.position,
       'NODE_ID' AS kind,
       'TARGET_TABLE_NODE_TYPE' AS basis,
       k.type_name AS node_type_name,
       k.table_source_name,
       k.table_schema,
       k.table_name,
       k.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim cl
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate
   AND o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT')
  JOIN graphitron_path_need_table pn
    ON pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
   AND jp.target_type = pn.target_type
  JOIN graphitron_node_keycolumn k
    ON k.graph_name = pn.graph_name AND COALESCE(jp.target_table, pn.landing_table) IS NOT NULL
   AND k.type_name = COALESCE(
         (SELECT tn.type_name FROM graphitron_node tn
           WHERE tn.graph_name = pn.graph_name AND tn.type_name = pn.target_type),
         (SELECT nt.node_type_name FROM graphitron_node_table nt WHERE nt.graph_name = pn.graph_name AND nt.table_source_name = COALESCE(jp.target_source_name, pn.landing_source_name)
             AND nt.table_schema = COALESCE(jp.target_schema, pn.landing_schema) AND nt.table_name = COALESCE(jp.target_table, pn.landing_table)))
 WHERE o.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table p2
                     LEFT JOIN graphitron_join_path jp2
                       ON jp2.graph_name = p2.graph_name AND jp2.coordinate = p2.coordinate
                      AND jp2.target_type = p2.target_type
                    WHERE p2.graph_name = pn.graph_name AND p2.coordinate = pn.coordinate
                      AND p2.target_type <> pn.target_type
                      AND (o.kind <> 'FIELD_ARGUMENT'
                           OR (COALESCE(jp2.target_source_name, p2.landing_source_name) = COALESCE(jp.target_source_name, pn.landing_source_name)
                               AND COALESCE(jp2.target_schema, p2.landing_schema) = COALESCE(jp.target_schema, pn.landing_schema)
                               AND COALESCE(jp2.target_table, p2.landing_table) = COALESCE(jp.target_table, pn.landing_table)))
                      AND COALESCE(
                            (SELECT t2.type_name FROM graphitron_node t2
                              WHERE t2.graph_name = p2.graph_name AND t2.type_name = p2.target_type),
                            (SELECT nt2.node_type_name FROM graphitron_node_table nt2 WHERE nt2.graph_name = p2.graph_name
                                AND nt2.table_source_name = COALESCE(jp2.target_source_name, p2.landing_source_name)
                                AND nt2.table_schema = COALESCE(jp2.target_schema, p2.landing_schema)
                                AND nt2.table_name = COALESCE(jp2.target_table, p2.landing_table)))
                          <> k.type_name)
   -- A record a @service takes decides ahead of every need, in the arm below.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter rp
                    WHERE rp.graph_name = o.graph_name AND rp.landing_coordinate = o.coordinate
                      AND rp.fill = 'ARGUMENT' AND rp.call_kind = 'SERVICE' AND rp.record_table IS NOT NULL)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member rm
                    WHERE rm.graph_name = o.graph_name AND rm.coordinate = o.coordinate
                      AND rm.stated_by = 'SERVICE' AND rm.record_table IS NOT NULL))
UNION ALL
-- An argument's or input field's bare @nodeId that a @service takes as a table's generated record, as
-- a parameter: the one node over the record's table, ahead of the field's return table and
-- @mutation(table:), the parameter's type saying which id the method takes. Only where every record
-- the occurrence fills is of that one table.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       k.table_schema || '.' || k.table_name AS bound,
       k.position,
       'NODE_ID' AS kind,
       'RECORD_TABLE_NODE_TYPE' AS basis,
       k.type_name AS node_type_name,
       k.table_source_name,
       k.table_schema,
       k.table_name,
       k.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim cl
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate
   AND o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT')
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = o.graph_name AND cp.landing_coordinate = o.coordinate
   AND cp.fill = 'ARGUMENT' AND cp.call_kind = 'SERVICE' AND cp.record_table IS NOT NULL
  JOIN graphitron_node_table nt
    ON nt.graph_name = cp.graph_name AND nt.table_source_name = cp.record_source_name
   AND nt.table_schema = cp.record_schema AND nt.table_name = cp.record_table AND nt.node_count = 1
  JOIN graphitron_node_keycolumn k
    ON k.graph_name = nt.graph_name AND k.type_name = nt.node_type_name
 WHERE o.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter c2
                    WHERE c2.graph_name = o.graph_name AND c2.landing_coordinate = o.coordinate
                      AND c2.fill = 'ARGUMENT' AND c2.call_kind = 'SERVICE' AND c2.record_table IS NOT NULL
                      AND NOT (c2.record_source_name = nt.table_source_name
                               AND c2.record_schema = nt.table_schema AND c2.record_table = nt.table_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member m2
                    WHERE m2.graph_name = o.graph_name AND m2.coordinate = o.coordinate
                      AND m2.stated_by = 'SERVICE' AND m2.record_table IS NOT NULL
                      AND NOT (m2.record_source_name = nt.table_source_name
                               AND m2.record_schema = nt.table_schema AND m2.record_table = nt.table_name)))
)
UNION ALL
(
-- The same as a bean member: the one node over the table whose record the member takes.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       k.table_schema || '.' || k.table_name AS bound,
       k.position,
       'NODE_ID' AS kind,
       'RECORD_TABLE_NODE_TYPE' AS basis,
       k.type_name AS node_type_name,
       k.table_source_name,
       k.table_schema,
       k.table_name,
       k.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim cl
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate
   AND o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT')
  JOIN graphitron_occurrence_binding_member bm
    ON bm.graph_name = o.graph_name AND bm.coordinate = o.coordinate
   AND bm.stated_by = 'SERVICE' AND bm.record_table IS NOT NULL
  JOIN graphitron_node_table nt
    ON nt.graph_name = bm.graph_name AND nt.table_source_name = bm.record_source_name
   AND nt.table_schema = bm.record_schema AND nt.table_name = bm.record_table AND nt.node_count = 1
  JOIN graphitron_node_keycolumn k
    ON k.graph_name = nt.graph_name AND k.type_name = nt.node_type_name
 WHERE o.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter c2
                    WHERE c2.graph_name = o.graph_name AND c2.landing_coordinate = o.coordinate
                      AND c2.fill = 'ARGUMENT' AND c2.call_kind = 'SERVICE' AND c2.record_table IS NOT NULL
                      AND NOT (c2.record_source_name = nt.table_source_name
                               AND c2.record_schema = nt.table_schema AND c2.record_table = nt.table_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member m2
                    WHERE m2.graph_name = o.graph_name AND m2.coordinate = o.coordinate
                      AND m2.stated_by = 'SERVICE' AND m2.record_table IS NOT NULL
                      AND NOT (m2.record_source_name = nt.table_source_name
                               AND m2.record_schema = nt.table_schema AND m2.record_table = nt.table_name)))
UNION ALL
(
-- An argument's or input field's id: ID with neither @nodeId nor @field written, named for its
-- target: the node its need reaches, on the terms above, all its needs reaching that one node, and
-- only where that node's table has no column of the name, as the own id. Not the id a node fetcher
-- decodes, which names no target: it is decoded by its own type id.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       k.table_schema || '.' || k.table_name AS bound,
       k.position,
       'NODE_ID' AS kind,
       'TARGET_ID_NAME' AS basis,
       k.type_name AS node_type_name,
       k.table_source_name,
       k.table_schema,
       k.table_name,
       k.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  LEFT JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  LEFT JOIN graphitron_argument a
    ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  JOIN graphitron_path_need_table pn
    ON pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
   AND jp.target_type = pn.target_type
  JOIN graphitron_node_keycolumn k
    ON k.graph_name = pn.graph_name AND COALESCE(jp.target_table, pn.landing_table) IS NOT NULL
   AND k.type_name = COALESCE(
         (SELECT tn.type_name FROM graphitron_node tn
           WHERE tn.graph_name = pn.graph_name AND tn.type_name = pn.target_type),
         (SELECT nt.node_type_name FROM graphitron_node_table nt WHERE nt.graph_name = pn.graph_name AND nt.table_source_name = COALESCE(jp.target_source_name, pn.landing_source_name)
             AND nt.table_schema = COALESCE(jp.target_schema, pn.landing_schema) AND nt.table_name = COALESCE(jp.target_table, pn.landing_table)))
 WHERE o.graph_name = ?1 AND (o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT') AND o.name = 'id'
   AND COALESCE(f.named_type, a.named_type) = 'ID'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_node npn
                    WHERE npn.graph_name = o.graph_name AND npn.argument_coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'COLUMN'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table p2
                     LEFT JOIN graphitron_join_path jp2
                       ON jp2.graph_name = p2.graph_name AND jp2.coordinate = p2.coordinate
                      AND jp2.target_type = p2.target_type
                    WHERE p2.graph_name = pn.graph_name AND p2.coordinate = pn.coordinate
                      AND p2.target_type <> pn.target_type
                      AND COALESCE(
                            (SELECT t2.type_name FROM graphitron_node t2
                              WHERE t2.graph_name = p2.graph_name AND t2.type_name = p2.target_type),
                            (SELECT nt2.node_type_name FROM graphitron_node_table nt2 WHERE nt2.graph_name = p2.graph_name
                                AND nt2.table_source_name = COALESCE(jp2.target_source_name, p2.landing_source_name)
                                AND nt2.table_schema = COALESCE(jp2.target_schema, p2.landing_schema)
                                AND nt2.table_name = COALESCE(jp2.target_table, p2.landing_table)))
                          <> k.type_name)
   AND NOT EXISTS (SELECT 1 FROM sql_column c
                    WHERE c.source_name = k.table_source_name AND c.table_schema = k.table_schema
                      AND c.table_name = k.table_name
                      AND (c.column_name_upper = 'ID' OR c.jooq_name_upper = 'ID')))
UNION ALL
-- A write's ID return with neither @nodeId nor @field: the id of the one node over the table the
-- write mutates, which is what the write hands back.
SELECT o.graph_name,
       o.coordinate,
       k.table_schema || '.' || k.table_name AS bound,
       k.position,
       'NODE_ID' AS kind,
       'WRITTEN_TABLE_NODE_TYPE' AS basis,
       k.type_name AS node_type_name,
       k.table_source_name,
       k.table_schema,
       k.table_name,
       k.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_producer_write w
    ON w.graph_name = o.graph_name AND w.coordinate = o.coordinate
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND f.named_type = 'ID'
  JOIN graphitron_node_keycolumn k
    ON k.graph_name = w.graph_name
   AND k.type_name = (SELECT nt.node_type_name FROM graphitron_node_table nt WHERE nt.graph_name = w.graph_name AND nt.table_source_name = w.table_source_name
                         AND nt.table_schema = w.table_schema AND nt.table_name = w.table_name)
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate))
)
)
)
