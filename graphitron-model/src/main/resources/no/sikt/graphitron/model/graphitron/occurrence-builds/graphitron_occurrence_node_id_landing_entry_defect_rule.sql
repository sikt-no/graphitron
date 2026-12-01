-- Node id landing defect rule: the rows the occurrence-builds stage writes into
-- graphitron_entry_defect. For example a node id with no typeName a filter compares on a table that is
-- not the node's gives one NODE_ID_LANDS_ON_TABLE row at the @nodeId.
-- A node id whose decode lands, but on a node table jOOQ generated no record for: every decode reads
-- the key off the node's own record, which such a table does not have. A decode is one a slot states a
-- shape for, or one a filter compares: a node id filter term, but under an override or a @lookupKey.
-- At the @nodeId, or at the argument or input field an inferred id is; the detail the table.
SELECT o.graph_name,
       COALESCE(da.source_name, el.source_name) AS source_name,
       COALESCE(da.source_line, el.source_line) AS source_line,
       COALESCE(da.source_column, el.source_column) AS source_column,
       'NODE_ID_TABLE_WITHOUT_RECORD' AS code,
       MIN(k.table_schema || '.' || k.table_name) AS detail,
       'occurrence-builds' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT s.graph_name, s.coordinate, s.bound FROM graphitron_occurrence_node_id_shape s
         WHERE s.graph_name = ?1
        UNION
        SELECT n.graph_name, n.coordinate, n.bound
          FROM graphitron_occurrence_filter_term ft
          JOIN graphitron_occurrence_node_id n ON n.graph_name = ft.graph_name AND n.coordinate = ft.coordinate
          JOIN graphitron_occurrence fo ON fo.graph_name = ft.graph_name AND fo.coordinate = ft.coordinate
         WHERE ft.graph_name = ?1
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                            WHERE ov.graph_name = ft.graph_name AND ov.coordinate = ft.coordinate)
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence ao
                             JOIN graphitron_directive_application lk
                               ON lk.graph_name = ao.graph_name AND lk.coordinate = ao.element_coordinate
                              AND lk.directive_name = 'lookupKey'
                            WHERE ao.graph_name = fo.graph_name AND ao.coordinate = fo.argument_coordinate)) d
  JOIN graphitron_occurrence_node_id k
    ON k.graph_name = d.graph_name AND k.coordinate = d.coordinate AND k.bound = d.bound AND k.position = 0
  JOIN sql_table st
    ON st.source_name = k.table_source_name AND st.table_schema = k.table_schema
   AND st.table_name = k.table_name AND st.record_class_fqn = 'org.jooq.Record'
  JOIN graphitron_occurrence o ON o.graph_name = d.graph_name AND o.coordinate = d.coordinate
  LEFT JOIN graphitron_directive_application da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  LEFT JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate AND da.graph_name IS NULL
 WHERE COALESCE(da.source_line, el.source_line) IS NOT NULL
 GROUP BY o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
          COALESCE(da.source_column, el.source_column)
UNION ALL
-- A node id a filter compares on a table its field's rows are on where it binds several nodes and
-- none on that table: each participant decodes the ids of its own node, and this one has none, so
-- no id says which of its rows it names. At the @nodeId, or at the argument or input field an
-- inferred id is; the detail the first such table. A term under an override or a @lookupKey is no
-- filter's, and one read per element of a list is LIST_ELEMENT_NODE_ID's.
SELECT o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
       COALESCE(da.source_column, el.source_column),
       'NODE_ID_PARTICIPANT_WITHOUT_NODE', MIN(ft.table_schema || '.' || ft.table_name), 'occurrence-builds',
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_filter_term ft
  JOIN graphitron_occurrence o ON o.graph_name = ft.graph_name AND o.coordinate = ft.coordinate
  LEFT JOIN graphitron_directive_application da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  LEFT JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate AND da.graph_name IS NULL
 WHERE ft.graph_name = ?1 AND COALESCE(da.source_line, el.source_line) IS NOT NULL
   AND (SELECT COUNT(DISTINCT n.bound) FROM graphitron_occurrence_node_id n
         WHERE n.graph_name = ft.graph_name AND n.coordinate = ft.coordinate) > 1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                    WHERE n.graph_name = ft.graph_name AND n.coordinate = ft.coordinate
                      AND n.table_source_name = ft.table_source_name AND n.table_schema = ft.table_schema
                      AND n.table_name = ft.table_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_list_element le
                    WHERE le.graph_name = ft.graph_name AND le.coordinate = ft.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = ft.graph_name AND ov.coordinate = ft.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence ao
                     JOIN graphitron_directive_application lk
                       ON lk.graph_name = ao.graph_name AND lk.coordinate = ao.element_coordinate
                      AND lk.directive_name = 'lookupKey'
                    WHERE ao.graph_name = o.graph_name AND ao.coordinate = o.argument_coordinate)
 GROUP BY o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
          COALESCE(da.source_column, el.source_column)
UNION ALL
-- A node id with no typeName: a filter compares, binding one node, on a table its field's rows are on
-- that is not the node's, where no join path from that table lands on the node's: the key the id
-- carries is on neither the row nor a row the filter reaches. Its node is the type its need reaches
-- where that is a node, so a participant of a field over several tables with no node of its own, or
-- a written path ending elsewhere, compares the id where its key is not. A named id is judged by the
-- two arms above on its paths, and an id built into a jOOQ record at the record. At the @nodeId, or
-- at the argument or input field an inferred id is; the detail the first such table. A term under an
-- override or a @lookupKey is no filter's, and one read per element of a list is LIST_ELEMENT_NODE_ID's.
SELECT o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
       COALESCE(da.source_column, el.source_column),
       'NODE_ID_LANDS_ON_TABLE', MIN(ft.table_schema || '.' || ft.table_name), 'occurrence-builds',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_filter_term ft
  JOIN graphitron_occurrence o ON o.graph_name = ft.graph_name AND o.coordinate = ft.coordinate
  LEFT JOIN graphitron_directive_application da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  LEFT JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate AND da.graph_name IS NULL
 WHERE ft.graph_name = ?1 AND COALESCE(da.source_line, el.source_line) IS NOT NULL
   AND (SELECT COUNT(DISTINCT n.bound) FROM graphitron_occurrence_node_id n
         WHERE n.graph_name = ft.graph_name AND n.coordinate = ft.coordinate) = 1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                    WHERE n.graph_name = ft.graph_name AND n.coordinate = ft.coordinate
                      AND n.table_source_name = ft.table_source_name AND n.table_schema = ft.table_schema
                      AND n.table_name = ft.table_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table pn
                     JOIN graphitron_join_path jp
                       ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
                      AND jp.target_type = pn.target_type
                     JOIN graphitron_occurrence_node_id n
                       ON n.graph_name = pn.graph_name AND n.coordinate = pn.coordinate
                      AND n.table_source_name = jp.target_source_name AND n.table_schema = jp.target_schema
                      AND n.table_name = jp.target_table
                    WHERE pn.graph_name = ft.graph_name AND pn.coordinate = ft.coordinate
                      AND pn.start_source_name = ft.table_source_name AND pn.start_schema = ft.table_schema
                      AND pn.start_table = ft.table_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim cl
                    WHERE cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
                      AND cl.kind = 'NODE_ID' AND cl.named IS NOT NULL)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot_record sr
                    WHERE sr.graph_name = o.graph_name AND sr.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_list_element le
                    WHERE le.graph_name = ft.graph_name AND le.coordinate = ft.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = ft.graph_name AND ov.coordinate = ft.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence ao
                     JOIN graphitron_directive_application lk
                       ON lk.graph_name = ao.graph_name AND lk.coordinate = ao.element_coordinate
                      AND lk.directive_name = 'lookupKey'
                    WHERE ao.graph_name = o.graph_name AND ao.coordinate = o.argument_coordinate)
 GROUP BY o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
          COALESCE(da.source_column, el.source_column)
UNION ALL
-- A named node id whose written or inferred path ends on a table other than the node's: the key the
-- id packs or unpacks is not on the rows the path reaches, an argument's or input field's own path
-- included. Reported once per @nodeId, the detail the table reached.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_LANDS_ON_TABLE', MIN(jp.target_schema || '.' || jp.target_table), 'occurrence-builds',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  JOIN graphitron_tabletype nt
    ON nt.graph_name = cl.graph_name AND nt.type_name = cl.named
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate
  JOIN graphitron_path p
    ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate
   AND p.origin IN ('WRITTEN', 'INHERITED', 'INFERRED')
  JOIN graphitron_join_path jp
    ON jp.graph_name = p.graph_name AND jp.coordinate = p.coordinate
   AND jp.target_type = p.target_type
 WHERE cl.graph_name = ?1 AND cl.kind = 'NODE_ID' AND da.source_line IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_node n WHERE n.graph_name = cl.graph_name AND n.type_name = cl.named)
   AND NOT (jp.target_source_name = nt.table_source_name AND jp.target_schema = nt.table_schema
            AND jp.target_table = nt.table_name)
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- A named node id with no route written, at a slot on a table other than the node's, where no one
-- foreign key joins the two, in either direction, a branch a @referenceFor names having its own
-- written path and the others none. An id that binds no table
-- predicate owes no route: one an argMapping entry hands to a call, itself, the input value holding
-- it or its whole argument; one under a @service, whose arguments all go to the method; and one
-- whose own @condition(override: true) takes the predicate on itself. An id whose input value is
-- built into a jOOQ record is judged at the record, below. Reported once per @nodeId, the detail the
-- slot's table.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_LANDS_ON_TABLE', MIN(jp.target_schema || '.' || jp.target_table), 'occurrence-builds',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  JOIN graphitron_tabletype nt
    ON nt.graph_name = cl.graph_name AND nt.type_name = cl.named
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate
  JOIN graphitron_path p
    ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate AND p.origin = 'EMPTY'
  JOIN graphitron_join_path jp
    ON jp.graph_name = p.graph_name AND jp.coordinate = p.coordinate
   AND jp.target_type = p.target_type
 WHERE cl.graph_name = ?1 AND cl.kind = 'NODE_ID' AND da.source_line IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_node n WHERE n.graph_name = cl.graph_name AND n.type_name = cl.named)
   AND NOT (jp.target_source_name = nt.table_source_name AND jp.target_schema = nt.table_schema
            AND jp.target_table = nt.table_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application dc
                     JOIN graphitron_ast_input_value_condition_entry ce
                       ON ce.graph_name = dc.graph_name AND ce.source_name = dc.source_name
                      AND ce.source_line = dc.source_line AND ce.source_column = dc.source_column
                    WHERE dc.graph_name = cl.graph_name AND dc.coordinate = cl.coordinate
                      AND dc.directive_name = 'condition' AND ce.override)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot_record sr
                    WHERE sr.graph_name = o.graph_name AND sr.coordinate = o.coordinate)
   -- A filter term binds a table predicate whatever a call is handed besides: a @condition's
   -- argMapping naming the id leaves the filter comparing it, unless an override suppresses it.
   AND (EXISTS (SELECT 1 FROM graphitron_occurrence_filter_term ft
                 WHERE ft.graph_name = o.graph_name AND ft.coordinate = o.coordinate
                   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                                    WHERE ov.graph_name = ft.graph_name AND ov.coordinate = ft.coordinate))
    OR NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing l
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
                        WHERE o.kind <> 'FIELD' AND fo.graph_name = o.graph_name
                          AND fo.coordinate = o.field_coordinate))
   AND COALESCE((SELECT tr.constraints FROM sql_table_reference tr
                  WHERE tr.source_name = jp.target_source_name AND tr.table_schema = jp.target_schema
                    AND tr.table_name = jp.target_table
                    AND tr.referenced_source_name = nt.table_source_name
                    AND tr.referenced_schema = nt.table_schema
                    AND tr.referenced_table = nt.table_name), 0)
       + COALESCE((SELECT tr.constraints FROM sql_table_reference tr
                    WHERE tr.source_name = nt.table_source_name
                      AND tr.table_schema = nt.table_schema
                      AND tr.table_name = nt.table_name
                      AND tr.referenced_source_name = jp.target_source_name
                      AND tr.referenced_schema = jp.target_schema
                      AND tr.referenced_table = jp.target_table), 0) <> 1
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- A single node's id inside an input object built into a jOOQ record whose columns take no whole key:
-- the record is not the node's own table, nor is there one path step from it that carries every key
-- column back, a longer path landing nothing. A written path ending off the node's table is the arm
-- above's. Once per @nodeId, the detail the record's table.
-- An id written without @nodeId, inferred, is reported at the argument or input field it is.
SELECT o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
       COALESCE(da.source_column, el.source_column),
       'NODE_ID_LANDS_ON_TABLE', MIN(bc.record_schema || '.' || bc.record_table), 'occurrence-builds',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_node_id_slot_record sr
  JOIN graphitron_occurrence_built_class bc
    ON bc.graph_name = sr.graph_name AND bc.coordinate = sr.parent_coordinate
   AND bc.class_name = sr.class_name
  JOIN graphitron_occurrence_node_id k
    ON k.graph_name = sr.graph_name AND k.coordinate = sr.coordinate AND k.position = 0
  JOIN graphitron_occurrence o ON o.graph_name = sr.graph_name AND o.coordinate = sr.coordinate
  LEFT JOIN graphitron_directive_application da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  LEFT JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate AND da.graph_name IS NULL
 WHERE sr.graph_name = ?1 AND COALESCE(da.source_line, el.source_line) IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot s
                WHERE s.graph_name = sr.graph_name AND s.coordinate = sr.coordinate AND s.slot = sr.class_name
                  AND s.slot_shape <> 'MISMATCH')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k2
                    WHERE k2.graph_name = k.graph_name AND k2.coordinate = k.coordinate
                      AND k2.bound <> k.bound)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                    WHERE d.graph_name = sr.graph_name AND d.coordinate = sr.coordinate AND d.slot = sr.class_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_path p
                     JOIN graphitron_join_path jp
                       ON jp.graph_name = p.graph_name AND jp.coordinate = p.coordinate
                      AND jp.target_type = p.target_type
                    WHERE p.graph_name = o.graph_name AND p.coordinate = o.coordinate
                      AND p.origin IN ('WRITTEN', 'INHERITED', 'INFERRED')
                      AND NOT (jp.target_source_name = k.table_source_name
                               AND jp.target_schema = k.table_schema AND jp.target_table = k.table_name))
 GROUP BY o.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
          COALESCE(da.source_column, el.source_column)
UNION ALL
-- A node id inside an input object built into a jOOQ record that is a list, or the id of several node
-- types, at the input field: a list of ids writes no one column, and a record takes one node's key, so
-- the record build does not place either yet.
SELECT DISTINCT el.graph_name, el.source_name, el.source_line, el.source_column,
       CASE WHEN f.list_depth > 0 THEN 'BUILD_NODE_ID_LIST_UNSUPPORTED' ELSE 'BUILD_NODE_ID_SEVERAL_TYPES_UNSUPPORTED' END,
       CAST(NULL AS VARCHAR), 'occurrence-builds',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_built_class bc
    ON bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate AND bc.record_table IS NOT NULL
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'INPUT_FIELD'
   AND EXISTS (SELECT 1 FROM graphitron_binding_claim cl
                WHERE cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate AND cl.kind = 'NODE_ID')
   AND (f.list_depth > 0
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k
                     JOIN graphitron_occurrence_node_id k2
                       ON k2.graph_name = k.graph_name AND k2.coordinate = k.coordinate AND k2.bound <> k.bound
                    WHERE k.graph_name = o.graph_name AND k.coordinate = o.coordinate))
