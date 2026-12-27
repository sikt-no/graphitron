-- How a node id lands at a place it is handed to, where it fits: one row per slot and node type, in
-- the shape graphitron_occurrence_node_id_shape stores. For example Query.filmByTuple(key:) lands on a
-- Record1<Integer> parameter as a tuple of the key's one column, RECORD_N, and a pair projecting
-- film_id into an Integer parameter lands as that column's value, KEY_VALUE.
-- Which shape each node id binding lands in at a root argument's parameter, judged once: the node
-- table's own record, a supertype of it for an id of several node types, a jOOQ tuple typed by the
-- key columns in key order, or the one key column's value. A landing nothing fits has no row.
-- Each parameter, routine step parameter, bean member and built record a node id lands on, under any
-- call, against each node table the id binds. One key column a pair projects is that column's value. The whole key lands only on its own
-- record, a record supertype for an id of several node types, or a jOOQ tuple whose degree is the
-- key's and whose type arguments are its columns' types in key order. An id of several node types
-- lands only on a record: a column value or a tuple names one node's key.
-- One row per node type: two node types on one table land in one record, each with a row of its own.
-- These are a node over a table's; a node a @construct builds is graphitron_occurrence_node_id_shape_constructed_rule's.
SELECT DISTINCT graph_name, coordinate, slot, node_type_name, 'TABLE' AS backing, decode_shape
  FROM (SELECT s.graph_name, s.coordinate, s.slot, k.node_type_name,
               CASE WHEN COALESCE(pj.node_type_name, lk.node_type_name) IS NOT NULL
                    THEN CASE WHEN s.landing_class = pc.binding_type
                               AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k2
                                                WHERE k2.graph_name = k.graph_name AND k2.coordinate = k.coordinate
                                                  AND k2.node_type_name <> k.node_type_name)
                              THEN 'KEY_VALUE' END
                    WHEN s.landing_class = NULLIF(t.record_class_fqn, 'org.jooq.Record') THEN 'OWN_RECORD'
                    WHEN EXISTS (SELECT 1 FROM graphitron_binding_claim_container kc
                                  WHERE kc.graph_name = o.graph_name AND kc.coordinate = o.element_coordinate)
                     AND EXISTS (SELECT 1 FROM sql_table_record_supertype st
                                  WHERE st.source_name = t.source_name AND st.table_schema = t.table_schema
                                    AND st.table_name = t.table_name AND st.supertype_name = s.landing_class)
                    THEN 'SUPERTYPE'
                    WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_node_id x
                                  WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                                    AND x.node_type_name = k.node_type_name AND x.position = tc.degree - 1)
                     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k2
                                      WHERE k2.graph_name = k.graph_name AND k2.coordinate = k.coordinate
                                        AND k2.node_type_name <> k.node_type_name)
                     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id x
                                      WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                                        AND x.node_type_name = k.node_type_name AND x.position >= tc.degree)
                     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id x
                                       JOIN sql_column xc
                                         ON xc.source_name = x.table_source_name AND xc.table_schema = x.table_schema
                                        AND xc.table_name = x.table_name AND xc.column_name = x.column_name
                                      WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                                        AND x.node_type_name = k.node_type_name
                                        AND NOT EXISTS (SELECT 1 FROM code_type_element_argument a
                                                         WHERE a.source_name = s.type_source_name
                                                           AND a.type_name = s.declared_type
                                                           AND a.position = x.position
                                                           AND a.argument_class = xc.binding_type))
                    THEN tc.kind || '_N'
               END AS decode_shape
          FROM graphitron_occurrence_node_id_slot s
          JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
          LEFT JOIN graphitron_occurrence_node_id_slot_parameter sp
            ON sp.graph_name = s.graph_name AND sp.coordinate = s.coordinate AND sp.slot = s.slot
          JOIN graphitron_occurrence_node_id k
            ON k.graph_name = s.graph_name AND k.coordinate = s.coordinate AND k.position = 0
          JOIN sql_table t
            ON t.source_name = k.table_source_name AND t.table_schema = k.table_schema
           AND t.table_name = k.table_name
          LEFT JOIN graphitron_occurrence_node_id_slot_projection pj
            ON pj.graph_name = sp.graph_name AND pj.call_coordinate = sp.call_coordinate
           AND pj.call = sp.call AND pj.position = sp.position AND pj.node_type_name = k.node_type_name
          -- A routine step's parameter projects the key column its pair's landing states.
          LEFT JOIN graphitron_occurrence_node_id_slot_step_parameter ss
            ON ss.graph_name = s.graph_name AND ss.coordinate = s.coordinate AND ss.slot = s.slot
          LEFT JOIN graphitron_join_path_step_parameter_pair spp
            ON spp.graph_name = ss.graph_name AND spp.coordinate = ss.step_coordinate
           AND spp.target_type = ss.target_type AND spp.position = ss.position
           AND spp.parameter_position = ss.parameter_position
          LEFT JOIN graphitron_argmapping_landing_key_column lk
            ON lk.graph_name = spp.graph_name AND lk.coordinate = spp.pair_coordinate
           AND lk.directive_name = spp.directive_name AND lk.ordinal = spp.ordinal AND lk.owner = spp.owner
           AND lk.target_kind = spp.target_kind AND lk.target_name = spp.target_name
           AND lk.call_coordinate = spp.coordinate AND lk.node_type_name = k.node_type_name
          LEFT JOIN graphitron_occurrence_node_id kp
            ON kp.graph_name = s.graph_name AND kp.coordinate = s.coordinate
           AND kp.node_type_name = COALESCE(pj.node_type_name, lk.node_type_name) AND kp.position = COALESCE(pj.key_position, lk.position)
          LEFT JOIN sql_column pc
            ON pc.source_name = kp.table_source_name AND pc.table_schema = kp.table_schema
           AND pc.table_name = kp.table_name AND pc.column_name = kp.column_name
          LEFT JOIN code_tuple_class tc ON tc.class_name = s.landing_class
         WHERE s.graph_name = ?1 AND s.kind <> 'RECORD' AND s.landing_class IS NOT NULL AND s.slot_shape <> 'MISMATCH') shaped
 WHERE decode_shape IS NOT NULL
UNION ALL
-- A single node's id inside an input object built into a jOOQ record, where every key position lands
-- in a column of it: its own key columns with no path, or the columns a path carries back to it.
SELECT s.graph_name, s.coordinate, s.slot, k.node_type_name, 'TABLE' AS backing,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_join_path_step st
                          WHERE st.graph_name = s.graph_name AND st.coordinate = s.coordinate
                            AND st.position = 0 AND st.from_source_name = bc.record_source_name
                            AND st.from_schema = bc.record_schema AND st.from_table = bc.record_table)
            THEN 'REFERENCING_RECORD' ELSE 'OWN_RECORD' END
  FROM graphitron_occurrence_node_id_slot s
  JOIN graphitron_occurrence_node_id_slot_record sr
    ON sr.graph_name = s.graph_name AND sr.coordinate = s.coordinate AND sr.class_name = s.slot
  JOIN graphitron_occurrence_built_class bc
    ON bc.graph_name = sr.graph_name AND bc.coordinate = sr.parent_coordinate
   AND bc.class_name = sr.class_name
  JOIN graphitron_occurrence_node_id k
    ON k.graph_name = s.graph_name AND k.coordinate = s.coordinate AND k.position = 0
 WHERE s.graph_name = ?1 AND s.slot_shape <> 'MISMATCH'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k2
                    WHERE k2.graph_name = k.graph_name AND k2.coordinate = k.coordinate
                      AND k2.node_type_name <> k.node_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id x
                    WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                      AND x.node_type_name = k.node_type_name
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot_record_column rc
                                       WHERE rc.graph_name = sr.graph_name AND rc.coordinate = sr.coordinate
                                         AND rc.class_name = sr.class_name AND rc.node_type_name = x.node_type_name
                                         AND rc.key_position = x.position))
