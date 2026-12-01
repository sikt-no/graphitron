-- The defects judging the node ids occurrence-bindings writes: a node id the generator would bind
-- against the one node over a table, where no node or several are, so no binding was written.
-- The key columns each unresolved argMapping projection could have meant, as the stage's
-- graphitron_entry_defect_key_column_rule states them for the rows written under each defect.
WITH key_column (graph_name, source_name, source_line, source_column, code, landing_coordinate, bound, position) AS (
  SELECT DISTINCT pr.graph_name, pr.source_name, pr.source_line, pr.source_column,
         'ARGMAPPING_KEY_COLUMN_UNRESOLVED', l.landing_coordinate, n.bound, n.position
    FROM graphitron_argmapping_landing l
    JOIN graphitron_argmapping_pair pr
      ON pr.graph_name = l.graph_name AND pr.coordinate = l.coordinate
     AND pr.directive_name = l.directive_name AND pr.ordinal = l.ordinal AND pr.owner = l.owner
     AND pr.target_name = l.target_name AND pr.target_kind = l.target_kind
    JOIN graphitron_occurrence_node_id n ON n.graph_name = l.graph_name AND n.coordinate = l.landing_coordinate
   WHERE l.graph_name = ?1 AND l.receives = 'COLUMN'
     AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing_key_column kc
                      WHERE kc.graph_name = l.graph_name AND kc.coordinate = l.coordinate
                        AND kc.directive_name = l.directive_name AND kc.ordinal = l.ordinal
                        AND kc.owner = l.owner AND kc.target_name = l.target_name AND kc.target_kind = l.target_kind
                        AND kc.call_coordinate = l.call_coordinate)
)
-- A bare @nodeId at an argument or input field that lands where no node is, three ways. A record a
-- @service takes, as a parameter or a bean member, of a table no node is over, the record deciding
-- ahead of every need. Else needs that land where no node is: no target type a node and no node over
-- any table they land on. Else, at a slot a @service takes, nothing at all to take the node from: no
-- record and no need landing on a table, the field returning none and naming none with
-- @mutation(table:). Any other slot with no need is not judged here, its table being one a need has
-- yet to state. Reported once per @nodeId, an occurrence in the detail.
SELECT da.graph_name,
       da.source_name,
       da.source_line,
       da.source_column,
       'NODE_ID_TARGET_UNRESOLVED' AS code,
       MIN(o.coordinate) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim cl
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate
   AND o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT')
  JOIN graphitron_directive_application da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
 WHERE da.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NULL AND da.source_line IS NOT NULL
   AND (((EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter rp
                     WHERE rp.graph_name = o.graph_name AND rp.landing_coordinate = o.coordinate
                       AND rp.fill = 'ARGUMENT' AND rp.call_kind = 'SERVICE'
                       AND rp.record_table IS NOT NULL)
             OR EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member rm
                         WHERE rm.graph_name = o.graph_name AND rm.coordinate = o.coordinate
                           AND rm.stated_by = 'SERVICE' AND rm.record_table IS NOT NULL))
         AND NOT (EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter qp
                     WHERE qp.graph_name = o.graph_name AND qp.landing_coordinate = o.coordinate
                       AND qp.fill = 'ARGUMENT' AND qp.call_kind = 'SERVICE'
                       AND qp.record_table IS NOT NULL
                       AND EXISTS (SELECT 1 FROM graphitron_node_table nt
                                    WHERE nt.graph_name = qp.graph_name
                                      AND nt.table_source_name = qp.record_source_name
                                      AND nt.table_schema = qp.record_schema
                                      AND nt.table_name = qp.record_table))
             OR EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member qm
                         WHERE qm.graph_name = o.graph_name AND qm.coordinate = o.coordinate
                           AND qm.stated_by = 'SERVICE' AND qm.record_table IS NOT NULL
                       AND EXISTS (SELECT 1 FROM graphitron_node_table nt
                                    WHERE nt.graph_name = qm.graph_name
                                      AND nt.table_source_name = qm.record_source_name
                                      AND nt.table_schema = qm.record_schema
                                      AND nt.table_name = qm.record_table))))
     OR (NOT (EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter sp
                     WHERE sp.graph_name = o.graph_name AND sp.landing_coordinate = o.coordinate
                       AND sp.fill = 'ARGUMENT' AND sp.call_kind = 'SERVICE'
                       AND sp.record_table IS NOT NULL)
             OR EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member sm
                         WHERE sm.graph_name = o.graph_name AND sm.coordinate = o.coordinate
                           AND sm.stated_by = 'SERVICE' AND sm.record_table IS NOT NULL))
         AND (EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter tp
                       WHERE tp.graph_name = o.graph_name AND tp.landing_coordinate = o.coordinate
                         AND tp.fill = 'ARGUMENT' AND tp.call_kind = 'SERVICE')
              OR EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member tm
                          WHERE tm.graph_name = o.graph_name AND tm.coordinate = o.coordinate
                            AND tm.stated_by = 'SERVICE'))
         AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table pn
                 LEFT JOIN graphitron_join_path jp
                   ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
                  AND jp.target_type = pn.target_type
                WHERE pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate
                  AND COALESCE(jp.target_table, pn.landing_table) IS NOT NULL))
     OR (NOT (EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter up
                     WHERE up.graph_name = o.graph_name AND up.landing_coordinate = o.coordinate
                       AND up.fill = 'ARGUMENT' AND up.call_kind = 'SERVICE'
                       AND up.record_table IS NOT NULL)
             OR EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member um
                         WHERE um.graph_name = o.graph_name AND um.coordinate = o.coordinate
                           AND um.stated_by = 'SERVICE' AND um.record_table IS NOT NULL))
   AND EXISTS (SELECT 1 FROM graphitron_path_need_table pn
                 LEFT JOIN graphitron_join_path jp
                   ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
                  AND jp.target_type = pn.target_type
                WHERE pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate
                  AND COALESCE(jp.target_table, pn.landing_table) IS NOT NULL)
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table pn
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
                                         AND nt.table_name = COALESCE(jp.target_table, pn.landing_table)))))))
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- A bare @nodeId at an argument or input field whose records or needs reach nodes but decide none:
-- a table several nodes declare themselves over, records of several tables, or participants that
-- disagree where the manual lets no one id stand for all. Reported once per @nodeId, an occurrence
-- in the detail.
SELECT da.graph_name,
       da.source_name,
       da.source_line,
       da.source_column,
       'NODE_ID_TARGET_AMBIGUOUS' AS code,
       MIN(o.coordinate) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim cl
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate
   AND o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT')
  JOIN graphitron_directive_application da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
 WHERE da.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NULL AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id b
                    WHERE b.graph_name = o.graph_name AND b.coordinate = o.coordinate)
   AND ((EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter rp
                     WHERE rp.graph_name = o.graph_name AND rp.landing_coordinate = o.coordinate
                       AND rp.fill = 'ARGUMENT' AND rp.call_kind = 'SERVICE'
                       AND rp.record_table IS NOT NULL
                       AND EXISTS (SELECT 1 FROM graphitron_node_table nt
                                    WHERE nt.graph_name = rp.graph_name
                                      AND nt.table_source_name = rp.record_source_name
                                      AND nt.table_schema = rp.record_schema
                                      AND nt.table_name = rp.record_table))
             OR EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member rm
                         WHERE rm.graph_name = o.graph_name AND rm.coordinate = o.coordinate
                           AND rm.stated_by = 'SERVICE' AND rm.record_table IS NOT NULL
                       AND EXISTS (SELECT 1 FROM graphitron_node_table nt
                                    WHERE nt.graph_name = rm.graph_name
                                      AND nt.table_source_name = rm.record_source_name
                                      AND nt.table_schema = rm.record_schema
                                      AND nt.table_name = rm.record_table)))
     OR (NOT (EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter sp
                     WHERE sp.graph_name = o.graph_name AND sp.landing_coordinate = o.coordinate
                       AND sp.fill = 'ARGUMENT' AND sp.call_kind = 'SERVICE'
                       AND sp.record_table IS NOT NULL)
             OR EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member sm
                         WHERE sm.graph_name = o.graph_name AND sm.coordinate = o.coordinate
                           AND sm.stated_by = 'SERVICE' AND sm.record_table IS NOT NULL))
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
                                     AND nt.table_name = COALESCE(jp.target_table, pn.landing_table)))))))
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- An input field's id: ID with neither @nodeId nor @field, landing on a table several nodes declare
-- themselves over: the name says it is a node's id and not which node's. Reported at the input field,
-- since what is missing is a directive there, at its declaration as the author wrote it: a field the
-- macro expansion minted has none, so the join to the entry is what leaves a minted field out.
SELECT e.graph_name,
       e.source_name,
       e.source_line,
       e.source_column,
       'NODE_ID_TARGET_AMBIGUOUS' AS code,
       MIN(o.coordinate) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_input_field_entry e
    ON e.graph_name = f.graph_name AND e.type_name = f.type_name AND e.name = f.field_name
  JOIN graphitron_path_need_table pn
    ON pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
   AND jp.target_type = pn.target_type
 WHERE e.graph_name = ?1 AND (o.kind = 'INPUT_FIELD' AND o.name = 'id' AND f.named_type = 'ID'
   AND COALESCE(jp.target_table, pn.landing_table) IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'COLUMN'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_node tn
                    WHERE tn.graph_name = pn.graph_name AND tn.type_name = pn.target_type)
   AND EXISTS (SELECT 1 FROM graphitron_node_table nt
                WHERE nt.graph_name = pn.graph_name
                  AND nt.table_source_name = COALESCE(jp.target_source_name, pn.landing_source_name)
                  AND nt.table_schema = COALESCE(jp.target_schema, pn.landing_schema)
                  AND nt.table_name = COALESCE(jp.target_table, pn.landing_table)
                  AND nt.node_count > 1))
 GROUP BY e.graph_name, e.source_name, e.source_line, e.source_column
UNION ALL
-- A write's ID return with neither @nodeId nor @field over a table no node declares itself over: the
-- id the write hands back is no node's. Reported at the @mutation, the occurrence in the detail.
SELECT pw.graph_name,
       pw.source_name,
       pw.source_line,
       pw.source_column,
       'NODE_ID_TARGET_UNRESOLVED' AS code,
       o.coordinate AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND f.named_type = 'ID'
  JOIN graphitron_producer_write pw
    ON pw.graph_name = f.graph_name AND pw.type_name = f.type_name AND pw.field_name = f.field_name
 WHERE pw.graph_name = ?1 AND (o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_node_table nt
                    WHERE nt.graph_name = pw.graph_name AND nt.table_source_name = pw.table_source_name
                      AND nt.table_schema = pw.table_schema AND nt.table_name = pw.table_name))
UNION ALL
-- The same over a table several nodes declare themselves over: the write names no node its id is.
-- Reported at the @mutation, the occurrence in the detail.
SELECT pw.graph_name,
       pw.source_name,
       pw.source_line,
       pw.source_column,
       'NODE_ID_TARGET_AMBIGUOUS' AS code,
       o.coordinate AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate AND f.named_type = 'ID'
  JOIN graphitron_producer_write pw
    ON pw.graph_name = f.graph_name AND pw.type_name = f.type_name AND pw.field_name = f.field_name
 WHERE pw.graph_name = ?1 AND (o.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_node_table nt
                WHERE nt.graph_name = pw.graph_name AND nt.table_source_name = pw.table_source_name
                  AND nt.table_schema = pw.table_schema AND nt.table_name = pw.table_name
                  AND nt.node_count > 1))
UNION ALL
-- A written argMapping path projecting out of a node id that resolves to no one key column, where the
-- pair is written: once per string, the key columns it could have meant being
-- graphitron_entry_defect_key_column's under it.
SELECT u.graph_name,
       u.source_name,
       u.source_line,
       u.source_column,
       u.code,
       MIN(u.detail) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT k.graph_name, k.source_name, k.source_line, k.source_column, k.code,
               CASE WHEN COUNT(DISTINCT k.bound) > 1
                    THEN 'the id has a key per member of the interface or union it names'
                    WHEN MIN(l.trailing_name) IS NOT NULL
                    THEN '''' || MIN(l.trailing_name) || ''', which is not a key column of '''
                         || MIN(n.node_type_name) || ''''
                    ELSE MIN(n.node_type_name) || ', whose key is ' || COUNT(*) || ' columns' END AS detail
          FROM key_column k
          JOIN graphitron_occurrence_node_id n
            ON n.graph_name = k.graph_name AND n.coordinate = k.landing_coordinate AND n.bound = k.bound
           AND n.position = k.position
          -- The landing of the pair written where the defect is.
          JOIN graphitron_argmapping_landing l
            ON l.graph_name = k.graph_name AND l.landing_coordinate = k.landing_coordinate
          JOIN graphitron_argmapping_pair pr
            ON pr.graph_name = l.graph_name AND pr.coordinate = l.coordinate
           AND pr.directive_name = l.directive_name AND pr.ordinal = l.ordinal AND pr.owner = l.owner
           AND pr.target_kind = l.target_kind AND pr.target_name = l.target_name AND pr.source_name = k.source_name
           AND pr.source_line = k.source_line AND pr.source_column = k.source_column
         GROUP BY k.graph_name, k.source_name, k.source_line, k.source_column, k.code, k.landing_coordinate) u
 WHERE u.graph_name = ?1
 GROUP BY u.graph_name, u.source_name, u.source_line, u.source_column, u.code
UNION ALL
-- A named node id at an argument or input field with no route written, whose path to the node's
-- table is inferred over its one foreign key and lands every key column on a column of the slot's
-- table, the column its step pairs it with, where a landed pair disagrees on the Java type jOOQ binds
-- them as: no predicate compares the decoded value with the column it binds. A key landing only in
-- part, as over a key the node's table declares, is decoded against the node's own table, where no
-- landed column is compared. The exclusions are the no-route rule's. Reported once per @nodeId, the
-- detail the key column.
SELECT da.graph_name,
       da.source_name,
       da.source_line,
       da.source_column,
       'NODE_ID_LANDING_TYPE_DISAGREES' AS code,
       MIN(k.column_name) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate
   AND o.kind IN ('INPUT_FIELD', 'FIELD_ARGUMENT')
  JOIN graphitron_path p
    ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate AND p.origin = 'INFERRED'
  JOIN graphitron_occurrence_node_id k
    ON k.graph_name = o.graph_name AND k.coordinate = o.coordinate
  JOIN graphitron_join_path_step_column sc
    ON sc.graph_name = p.graph_name AND sc.coordinate = p.coordinate
   AND sc.target_type = p.target_type
   AND sc.to_source_name = k.table_source_name AND sc.to_schema = k.table_schema
   AND sc.to_table = k.table_name AND sc.to_column = k.column_name
  JOIN sql_column lc
    ON lc.source_name = sc.from_source_name AND lc.table_schema = sc.from_schema
   AND lc.table_name = sc.from_table AND lc.column_name = sc.from_column
  JOIN sql_column nc
    ON nc.source_name = k.table_source_name AND nc.table_schema = k.table_schema
   AND nc.table_name = k.table_name AND nc.column_name = k.column_name
 WHERE da.graph_name = ?1 AND (cl.kind = 'NODE_ID' AND cl.named IS NOT NULL AND da.source_line IS NOT NULL
   AND lc.binding_type <> nc.binding_type
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k2
                    WHERE k2.graph_name = k.graph_name AND k2.coordinate = k.coordinate
                      AND k2.bound = k.bound
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column s2
                                       WHERE s2.graph_name = sc.graph_name
                                         AND s2.coordinate = sc.coordinate
                                         AND s2.target_type = sc.target_type
                                         AND s2.to_source_name = k2.table_source_name
                                         AND s2.to_schema = k2.table_schema
                                         AND s2.to_table = k2.table_name
                                         AND s2.to_column = k2.column_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application dc
                     JOIN graphitron_ast_input_value_condition_entry ce
                       ON ce.graph_name = dc.graph_name AND ce.source_name = dc.source_name
                      AND ce.source_line = dc.source_line AND ce.source_column = dc.source_column
                    WHERE dc.graph_name = cl.graph_name AND dc.coordinate = cl.coordinate
                      AND dc.directive_name = 'condition' AND ce.override)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                    WHERE l.graph_name = o.graph_name AND l.landing_coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                    WHERE l.graph_name = o.graph_name AND l.landing_coordinate = o.parent_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
                    WHERE l.graph_name = o.graph_name AND l.landing_coordinate = o.argument_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence fo
                     JOIN graphitron_claim pc
                       ON pc.graph_name = fo.graph_name AND pc.coordinate = fo.element_coordinate
                      AND pc.kind = 'SERVICE'
                     JOIN graphitron_claim_kind pk ON pk.kind = pc.kind AND pk.family = 'PRODUCER'
                    WHERE fo.graph_name = o.graph_name AND fo.coordinate = o.field_coordinate))
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- A foreign @nodeId the stage wrote no binding for, at each keyColumns element that names no column
-- of the table the field's row is read from, or more than one: a key missing a column packs a
-- different id, which is why the binding is absent. Reported at the element as written, the detail
-- its spelling, once per element.
SELECT DISTINCT e.graph_name,
       e.source_name,
       e.source_line,
       e.source_column,
       'COLUMN_UNRESOLVED' AS code,
       e.column_ref AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  JOIN graphitron_ast_foreign_node_id_keycolumn_entry e
    ON e.graph_name = da.graph_name AND e.source_name = da.source_name
   AND e.application_line = da.source_line AND e.application_column = da.source_column
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
 WHERE cl.graph_name = ?1 AND (cl.kind = 'FOREIGN_NODE_ID' AND n.landing_table IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_foreign_node_id fb
                    WHERE fb.graph_name = o.graph_name AND fb.coordinate = o.coordinate)
   AND (SELECT COUNT(*) FROM sql_column_spelling c
         WHERE c.source_name = n.landing_source_name AND c.table_schema = n.landing_schema
           AND c.table_name = n.landing_table
           AND c.spelling_upper = UPPER(e.column_ref) AND c.reach = 1) <> 1)
