-- How an id of a node a @construct builds lands at the developer code it is handed to, in the shape
-- graphitron_occurrence_node_id_shape stores: one row per slot and node type. Such an id is taken in
-- only by a parameter or a bean member, and the node has no record of its own, so its key lands only
-- as one key slot's value, which an argMapping pair projects, or as a jOOQ tuple of the whole key.
-- A key slot's type is the component graphitron_construct_component states for it, the type every
-- construct of the node fills it with. Developer code is a @service, @condition or @routine method or a getter: a
-- write's or an expression's parameter is no such code, and states no shape.
-- One key slot a pair projects, its component's value.
SELECT s.graph_name, s.coordinate, s.slot, ct.node_type_name, 'CONSTRUCTED' AS backing, 'KEY_VALUE' AS decode_shape
  FROM graphitron_occurrence_node_id_slot s
  JOIN graphitron_occurrence_node_id_type_constructed ct
    ON ct.graph_name = s.graph_name AND ct.coordinate = s.coordinate
  JOIN graphitron_occurrence_node_id_slot_parameter sp
    ON sp.graph_name = s.graph_name AND sp.coordinate = s.coordinate AND sp.slot = s.slot
  JOIN graphitron_occurrence_node_id_slot_projection pj
    ON pj.graph_name = sp.graph_name AND pj.call_coordinate = sp.call_coordinate AND pj.call = sp.call
   AND pj.position = sp.position AND pj.node_type_name = ct.node_type_name
  JOIN graphitron_node_key_written w
    ON w.graph_name = pj.graph_name AND w.type_name = pj.node_type_name AND w.position = pj.key_position
  JOIN graphitron_construct_component cc
    ON cc.graph_name = w.graph_name AND cc.type_name = w.type_name AND cc.slot = w.spelling
 WHERE s.graph_name = ?1 AND s.kind = 'PARAMETER' AND s.slot_shape <> 'MISMATCH'
   AND s.landing_class = cc.java_type
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter cp
                WHERE cp.graph_name = sp.graph_name AND cp.coordinate = sp.call_coordinate
                  AND cp.call = sp.call AND cp.position = sp.position
                  AND cp.call_kind IN ('SERVICE', 'CONDITION', 'ROUTINE', 'GETTER'))
UNION ALL
-- The whole key, a jOOQ tuple whose degree is the key's and whose type arguments are its components'
-- types in key order, where every key slot has a component, as graphitron_node_constructed_keyed
-- states.
SELECT s.graph_name, s.coordinate, s.slot, ct.node_type_name, 'CONSTRUCTED' AS backing, tc.kind || '_N' AS decode_shape
  FROM graphitron_occurrence_node_id_slot s
  JOIN graphitron_occurrence_node_id_type_constructed ct
    ON ct.graph_name = s.graph_name AND ct.coordinate = s.coordinate
  JOIN graphitron_node_constructed_keyed nk
    ON nk.graph_name = ct.graph_name AND nk.type_name = ct.node_type_name
  JOIN code_tuple_class tc ON tc.class_name = s.landing_class
 WHERE s.graph_name = ?1 AND s.kind IN ('PARAMETER', 'MEMBER') AND s.slot_shape <> 'MISMATCH'
   AND (s.kind = 'MEMBER'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot_parameter sp
                     JOIN graphitron_occurrence_call_parameter cp
                       ON cp.graph_name = sp.graph_name AND cp.coordinate = sp.call_coordinate
                      AND cp.call = sp.call AND cp.position = sp.position
                    WHERE sp.graph_name = s.graph_name AND sp.coordinate = s.coordinate AND sp.slot = s.slot
                      AND cp.call_kind IN ('SERVICE', 'CONDITION', 'ROUTINE', 'GETTER')))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot_parameter sp
                     JOIN graphitron_occurrence_node_id_slot_projection pj
                       ON pj.graph_name = sp.graph_name AND pj.call_coordinate = sp.call_coordinate
                      AND pj.call = sp.call AND pj.position = sp.position
                    WHERE sp.graph_name = s.graph_name AND sp.coordinate = s.coordinate AND sp.slot = s.slot
                      AND pj.node_type_name = ct.node_type_name)
   AND tc.degree = (SELECT COUNT(*) FROM graphitron_node_key_written w
                     WHERE w.graph_name = ct.graph_name AND w.type_name = ct.node_type_name)
   -- Every type argument is the component of the slot at its position.
   AND NOT EXISTS (SELECT 1 FROM graphitron_node_key_written w
                    JOIN graphitron_construct_component cc
                      ON cc.graph_name = w.graph_name AND cc.type_name = w.type_name AND cc.slot = w.spelling
                   WHERE w.graph_name = ct.graph_name AND w.type_name = ct.node_type_name
                     AND NOT EXISTS (SELECT 1 FROM code_type_element_argument a
                                      WHERE a.argument_class = cc.java_type AND a.source_name = s.type_source_name
                                        AND a.type_name = s.declared_type AND a.position = w.position))
