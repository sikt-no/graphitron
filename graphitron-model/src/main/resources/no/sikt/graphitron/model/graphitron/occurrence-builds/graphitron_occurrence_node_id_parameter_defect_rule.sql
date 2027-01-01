-- A call parameter a single node's id lands on that the id reaches no way, the rows the
-- occurrence-builds stage writes into graphitron_occurrence_node_id_parameter_defect, which its build
-- defect rule raises at the @nodeId or at the call. For example Query.greetings(userId:), a Film id
-- handed to the String userId parameter of its @service, draws NODE_ID_KEY_ARITY_EXCEEDS_SLOT.
-- A parameter binding on the slot with no graphitron_occurrence_binding_extraction row, which
-- occurrence-builds writes and sweeps before this rule runs. Which way it fails is the code, chosen
-- from the stored facts beside it: a key column the pair names whose value the parameter cannot take;
-- a pair naming no column at a parameter of one value; a place not in the id's shape; a tuple of the
-- key's degree typed otherwise; any other class, a whole key landing only on its record or a tuple of
-- it. A named column that is no key column is ARGMAPPING_KEY_COLUMN_UNRESOLVED's, and a list at a
-- routine is deferred, to the build defect rule.
SELECT sp.graph_name, sp.call_coordinate, sp.call, sp.position,
       CASE WHEN pj.position IS NOT NULL THEN 'NODE_ID_KEY_COLUMN_TYPE_DISAGREEMENT'
            WHEN l.receives = 'WHOLE' AND s.slot_shape <> 'MISMATCH' AND tc.class_name IS NULL
            THEN 'NODE_ID_COLUMN_UNNAMED'
            WHEN s.slot_shape = 'MISMATCH' THEN 'NODE_ID_SLOT_SHAPE_MISMATCH'
            WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_node_id x
                          WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                            AND x.node_type_name = k.node_type_name AND x.position = tc.degree - 1)
             AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id x
                              WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                                AND x.node_type_name = k.node_type_name AND x.position >= tc.degree)
            THEN 'NODE_ID_KEY_TUPLE_TYPE_DISAGREEMENT'
            ELSE 'NODE_ID_KEY_ARITY_EXCEEDS_SLOT' END AS code,
       CASE WHEN pj.position IS NOT NULL
            THEN 'key column ' || c.column_name || ' is ' || c.binding_type
                 || ', and the parameter it binds to is declared ' || COALESCE(s.declared_type, s.erased_class)
                 || ': Declare it '
                 || CASE WHEN s.list_depth > 0 THEN 'List<' || REGEXP_REPLACE(c.binding_type, '^.*[.]', '') || '>'
                         ELSE REGEXP_REPLACE(c.binding_type, '^.*[.]', '') END
            ELSE cp.parameter_name END AS detail
  FROM graphitron_occurrence_node_id_slot_parameter sp
  JOIN graphitron_occurrence_node_id_slot s
    ON s.graph_name = sp.graph_name AND s.coordinate = sp.coordinate AND s.slot = sp.slot
  -- The parameter as its call declares it, which names it.
  JOIN graphitron_occurrence_call_declared_parameter cp
    ON cp.graph_name = sp.graph_name AND cp.coordinate = sp.call_coordinate AND cp.call = sp.call
   AND cp.position = sp.position
  JOIN graphitron_occurrence_binding_parameter b
    ON b.graph_name = sp.graph_name AND b.call_coordinate = sp.call_coordinate AND b.call = sp.call
   AND b.position = sp.position
  -- A single node's id, binding one table; a container's is judged as a container.
  JOIN graphitron_occurrence_node_id k
    ON k.graph_name = s.graph_name AND k.coordinate = s.coordinate AND k.position = 0
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k2
                    WHERE k2.graph_name = k.graph_name AND k2.coordinate = k.coordinate
                      AND k2.node_type_name <> k.node_type_name)
  LEFT JOIN graphitron_occurrence_call_parameter_pair pp
    ON pp.graph_name = cp.graph_name AND pp.coordinate = cp.coordinate AND pp.call = cp.call
   AND pp.position = cp.position
  LEFT JOIN graphitron_argmapping_landing_occurrence l
    ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
   AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal AND l.owner = pp.owner
   AND l.target_kind = pp.target_kind AND l.target_name = pp.target_name AND l.call_coordinate = pp.coordinate
   AND l.landing_coordinate = s.coordinate
  LEFT JOIN graphitron_occurrence_node_id_slot_projection pj
    ON pj.graph_name = sp.graph_name AND pj.call_coordinate = sp.call_coordinate AND pj.call = sp.call
   AND pj.position = sp.position
  LEFT JOIN graphitron_occurrence_node_id n
    ON n.graph_name = pj.graph_name AND n.coordinate = pj.coordinate AND n.node_type_name = pj.node_type_name
   AND n.position = pj.key_position
  LEFT JOIN sql_column c
    ON c.source_name = n.table_source_name AND c.table_schema = n.table_schema
   AND c.table_name = n.table_name AND c.column_name = n.column_name
  LEFT JOIN code_tuple_class tc ON tc.class_name = s.landing_class
 WHERE sp.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_extraction e
                    WHERE e.graph_name = b.graph_name AND e.coordinate = b.coordinate AND e.bound = b.bound)
   AND NOT (cp.call_kind = 'ROUTINE' AND s.list_depth > 0)
   AND (l.receives IS DISTINCT FROM 'COLUMN' OR pj.position IS NOT NULL)
UNION ALL
-- The same for an id of a node a @construct builds, whose key is its slots rather than a table's
-- columns: a key slot the pair names whose component the parameter cannot take; a pair naming no slot
-- at a parameter of one value; a place not in the id's shape; a tuple of the key's degree typed
-- otherwise; any other class, the whole key landing only on a tuple of it.
SELECT sp.graph_name, sp.call_coordinate, sp.call, sp.position,
       CASE WHEN pj.position IS NOT NULL THEN 'NODE_ID_KEY_COLUMN_TYPE_DISAGREEMENT'
            WHEN s.slot_shape <> 'MISMATCH'
             AND NOT EXISTS (SELECT 1 FROM code_tuple_class tc WHERE tc.class_name = s.landing_class)
             AND EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_pair pp
                           JOIN graphitron_argmapping_landing_occurrence l
                             ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
                            AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal
                            AND l.owner = pp.owner AND l.target_kind = pp.target_kind
                            AND l.target_name = pp.target_name AND l.call_coordinate = pp.coordinate
                          WHERE pp.graph_name = cp.graph_name AND pp.coordinate = cp.coordinate
                            AND pp.call = cp.call AND pp.position = cp.position
                            AND l.landing_coordinate = s.coordinate AND l.receives = 'WHOLE')
            THEN 'NODE_ID_COLUMN_UNNAMED'
            WHEN s.slot_shape = 'MISMATCH' THEN 'NODE_ID_SLOT_SHAPE_MISMATCH'
            WHEN EXISTS (SELECT 1 FROM code_tuple_class tc
                          WHERE tc.class_name = s.landing_class
                            AND tc.degree = (SELECT COUNT(*) FROM graphitron_node_key_written w
                                              WHERE w.graph_name = ct.graph_name AND w.type_name = ct.node_type_name))
            THEN 'NODE_ID_KEY_TUPLE_TYPE_DISAGREEMENT'
            ELSE 'NODE_ID_KEY_ARITY_EXCEEDS_SLOT' END AS code,
       CASE WHEN pj.position IS NOT NULL
            THEN (SELECT 'key slot ' || w.spelling || ' is ' || cc.java_type
                         || ', and the parameter it binds to is declared ' || COALESCE(s.declared_type, s.erased_class)
                         || ': Declare it '
                         || CASE WHEN s.list_depth > 0 THEN 'List<' || REGEXP_REPLACE(cc.java_type, '^.*[.]', '') || '>'
                                 ELSE REGEXP_REPLACE(cc.java_type, '^.*[.]', '') END
                    FROM graphitron_node_key_written w
                    JOIN graphitron_construct_component cc
                      ON cc.graph_name = w.graph_name AND cc.type_name = w.type_name AND cc.slot = w.spelling
                   WHERE w.graph_name = pj.graph_name AND w.type_name = pj.node_type_name
                     AND w.position = pj.key_position)
            ELSE cp.parameter_name END AS detail
  FROM graphitron_occurrence_node_id_slot_parameter sp
  JOIN graphitron_occurrence_node_id_slot s
    ON s.graph_name = sp.graph_name AND s.coordinate = sp.coordinate AND s.slot = sp.slot
  JOIN graphitron_occurrence_call_declared_parameter cp
    ON cp.graph_name = sp.graph_name AND cp.coordinate = sp.call_coordinate AND cp.call = sp.call
   AND cp.position = sp.position
  JOIN graphitron_occurrence_node_id_type_constructed ct
    ON ct.graph_name = s.graph_name AND ct.coordinate = s.coordinate
  LEFT JOIN graphitron_occurrence_node_id_slot_projection pj
    ON pj.graph_name = sp.graph_name AND pj.call_coordinate = sp.call_coordinate AND pj.call = sp.call
   AND pj.position = sp.position AND pj.node_type_name = ct.node_type_name
 WHERE sp.graph_name = ?1 AND cp.call_kind IN ('SERVICE', 'CONDITION', 'ROUTINE', 'GETTER')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                    WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate AND d.slot = s.slot)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_pair pp
                     JOIN graphitron_argmapping_landing_occurrence l
                       ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
                      AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal
                      AND l.owner = pp.owner AND l.target_kind = pp.target_kind
                      AND l.target_name = pp.target_name AND l.call_coordinate = pp.coordinate
                    WHERE pp.graph_name = cp.graph_name AND pp.coordinate = cp.coordinate
                      AND pp.call = cp.call AND pp.position = cp.position
                      AND l.landing_coordinate = s.coordinate AND l.receives = 'COLUMN'
                      AND pj.position IS NULL)
