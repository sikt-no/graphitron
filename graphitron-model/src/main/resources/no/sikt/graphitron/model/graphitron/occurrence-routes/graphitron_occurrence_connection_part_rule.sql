-- Connection part rule: the rows the occurrence-routes stage writes into
-- graphitron_occurrence_connection_part, the TENANT part of each routed connection, read off the
-- connection's stored ROUTED rows, which the stage writes before it reads this rule, and the
-- VOUCHED_FOR part of each field a voucher guards. A root and a child of a graph with a tenant column
-- are routed by the tenant; of a graph that accepts vouchers, only a guarded field is routed.
-- A routed root call whose sources name no tenant: unreachable where a slot naming a tenant on every
-- request is always there, one read off a node id of several node types naming one only for an id of
-- its own member; an empty answer where every slot read per element is its own argument's and the
-- producer has an empty answer, which it returns without a connection; refused otherwise.
SELECT c.graph_name, c.coordinate, 'TENANT' AS part, c.outcome,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_slot s
                          WHERE s.graph_name = c.graph_name AND s.producer_coordinate = c.coordinate
                            AND s.guaranteed = TRUE
                            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_several_types st
                                             WHERE st.graph_name = s.graph_name AND st.coordinate = s.coordinate))
              THEN 'UNREACHABLE'
            WHEN e.coordinate IS NOT NULL
                 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_slot s
                                  WHERE s.graph_name = c.graph_name AND s.producer_coordinate = c.coordinate
                                    AND s.per_element = TRUE AND s.own_argument = FALSE)
              THEN 'EMPTY'
            ELSE 'REFUSE' END AS when_empty
  FROM graphitron_occurrence_connection c
  JOIN graphitron_occurrence_producer p ON p.graph_name = c.graph_name AND p.coordinate = c.coordinate
  LEFT JOIN graphitron_occurrence_producer_empty e ON e.graph_name = c.graph_name AND e.coordinate = c.coordinate
 WHERE c.graph_name = ?1 AND c.outcome = 'ROUTED' AND p.start = 'ROOT'
UNION ALL
-- A routed child, routed by its parent row's tenant where its field's first key fans out: an empty
-- answer where the parent row's column may be null, its child then answering empty, and unreachable
-- otherwise.
SELECT c.graph_name, c.coordinate, 'TENANT', c.outcome,
       CASE WHEN pc.nullable = TRUE THEN 'EMPTY' ELSE 'UNREACHABLE' END
  FROM graphitron_occurrence_connection c
  JOIN graphitron_occurrence_producer p ON p.graph_name = c.graph_name AND p.coordinate = c.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_field_tenant_fan_out tf
    ON tf.graph_name = f.graph_name AND tf.element_coordinate = f.coordinate
   AND tf.target_type = ft.target_type_name
  LEFT JOIN graphitron_tabletype dt ON dt.graph_name = f.graph_name AND dt.type_name = f.type_name
  LEFT JOIN sql_column pc
    ON pc.source_name = dt.table_source_name AND pc.table_schema = dt.table_schema
   AND pc.table_name = dt.table_name AND pc.column_name = tf.parent_column
 WHERE c.graph_name = ?1 AND c.outcome = 'ROUTED' AND p.start = 'CHILD'
UNION ALL
-- A field a voucher guards, routed by the vouched-for values of the voucher its parent entity was handed:
-- a parent handed none answers the field null, which the guard's refusal of a non-null field makes a
-- legal answer, and takes no connection.
SELECT c.graph_name, c.coordinate, 'VOUCHED_FOR', c.outcome, 'NULL'
  FROM graphitron_occurrence_connection c
  JOIN graphitron_occurrence o ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate
  JOIN graphitron_voucher_guard g ON g.graph_name = o.graph_name AND g.coordinate = o.element_coordinate
 WHERE c.graph_name = ?1 AND c.outcome = 'ROUTED'
