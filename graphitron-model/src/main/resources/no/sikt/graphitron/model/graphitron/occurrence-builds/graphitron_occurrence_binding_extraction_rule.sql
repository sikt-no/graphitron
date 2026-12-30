-- Binding extraction rule: the rows the occurrence-builds stage writes into
-- graphitron_occurrence_binding_extraction.
-- How the value an argument or input field supplies reaches the call parameter, the routine step's
-- parameter or the built class's member it binds, decided once for every reader of any, as two facts:
-- what each value is turned into, and the container the values are gathered in.
-- What each value is turned into, at a parameter: one generated scalar's component where the binding's
-- pair names one past it; a node id decoded into its record, the parameter taking the key column the
-- pair names past the id or the record or a tuple of the key whole, as graphitron_occurrence_node_id_shape
-- states at the slot, and never the id as sent (Alf, 2026-11-26); an input object built into the class
-- graphitron_occurrence_built_class states; an enum value as the constant of its name where the
-- parameter takes values of a Java enum, as the declared parameter states it; and as it arrives
-- otherwise. In that order, the first that holds. Decided from the kind of the type the value is and
-- the Java type taking it together: an enum value reaching a String takes its name as sent.
-- The container, from the class the parameter is declared as: an array where a routine takes many or
-- a Java parameter is an array, a set where the Java parameter erases to java.util.Set, a list where it
-- takes many otherwise, and one value where it takes one.
SELECT b.graph_name,
       b.coordinate,
       b.bound,
       'PARAMETER' AS kind,
       CASE WHEN al.trailing_name IS NOT NULL THEN 'SCALAR_COMPONENT'
            WHEN ns.coordinate IS NOT NULL THEN 'NODE_ID_RECORD'
            WHEN it.type_kind = 'INPUT_OBJECT'
             AND EXISTS (SELECT 1 FROM graphitron_occurrence_built_class bc
                          WHERE bc.graph_name = b.graph_name AND bc.coordinate = b.coordinate) THEN 'BUILT'
            WHEN it.type_kind = 'ENUM' AND dp.extraction = 'ENUM_VALUE_OF' THEN 'ENUM_VALUE_OF'
            ELSE 'AS_SENT' END AS extraction,
       CASE WHEN b.call_kind = 'ROUTINE' AND dp.takes_many THEN 'ARRAY'
            WHEN NOT dc.element_stated THEN 'ARRAY'
            WHEN mp.erased_class = 'java.util.Set' THEN 'SET'
            WHEN dp.takes_many THEN 'LIST'
            ELSE 'SINGLE' END AS container,
       COALESCE(al.trailing_name, kn.column_name) AS component
  FROM graphitron_occurrence_binding_parameter b
  LEFT JOIN graphitron_occurrence_input_type it
    ON it.graph_name = b.graph_name AND it.coordinate = b.coordinate
  LEFT JOIN graphitron_occurrence_call_parameter_pair pp
    ON pp.graph_name = b.graph_name AND pp.coordinate = b.call_coordinate AND pp.call = b.call
   AND pp.position = b.position
  LEFT JOIN graphitron_argmapping_landing_occurrence al
    ON al.graph_name = pp.graph_name AND al.coordinate = pp.pair_coordinate
   AND al.directive_name = pp.directive_name AND al.ordinal = pp.ordinal AND al.owner = pp.owner
   AND al.target_kind = pp.target_kind AND al.target_name = pp.target_name
   AND al.call_coordinate = pp.coordinate AND al.receives = 'COMPONENT'
  -- The @nodeId slot the parameter is, and the key position its pair names past the id: a column of a
  -- node over a table, or a key slot of a node a @construct builds.
  LEFT JOIN graphitron_occurrence_node_id_slot_parameter ns
    ON ns.graph_name = b.graph_name AND ns.call_coordinate = b.call_coordinate AND ns.call = b.call
   AND ns.position = b.position
  LEFT JOIN graphitron_argmapping_landing_key_column lk
    ON lk.graph_name = pp.graph_name AND lk.coordinate = pp.pair_coordinate
   AND lk.directive_name = pp.directive_name AND lk.ordinal = pp.ordinal AND lk.owner = pp.owner
   AND lk.target_kind = pp.target_kind AND lk.target_name = pp.target_name
   AND lk.call_coordinate = pp.coordinate AND lk.landing_coordinate = ns.coordinate
  LEFT JOIN graphitron_occurrence_node_id kn
    ON kn.graph_name = lk.graph_name AND kn.coordinate = lk.landing_coordinate
   AND kn.node_type_name = lk.node_type_name
   AND kn.position = lk.position
  -- How the call parameter takes its argument, as the call declares it.
  LEFT JOIN graphitron_occurrence_call_declared_parameter dp
    ON dp.graph_name = b.graph_name AND dp.coordinate = b.call_coordinate AND dp.call = b.call
   AND dp.position = b.position
  -- The class it declares, a Java array's as its own, and the class a Java parameter erases to.
  LEFT JOIN graphitron_occurrence_call_declared_parameter_class dc
    ON dc.graph_name = dp.graph_name AND dc.coordinate = dp.coordinate AND dc.call = dp.call
   AND dc.position = dp.position
  LEFT JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = dp.graph_name AND cm.coordinate = dp.coordinate AND cm.call = dp.call
   AND dp.declared_in = 'JAVA'
  LEFT JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
   AND mp.position = dp.position
 -- A node id reaches its parameter only where a decode shape fits the slot: the named column's value
 -- where the pair names one, else the record or a tuple of the key taken whole. One no shape fits
 -- has no row, and its refusal is the build defect rule's, which runs after this in the stage.
 WHERE b.graph_name = ?1
   AND (ns.coordinate IS NULL OR al.trailing_name IS NOT NULL
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape sh
                    WHERE sh.graph_name = ns.graph_name AND sh.coordinate = ns.coordinate AND sh.slot = ns.slot
                      AND (sh.decode_shape = 'KEY_VALUE') = (lk.position IS NOT NULL)))
UNION ALL
-- At a member: a node id decoded into its record, as graphitron_occurrence_node_id_shape states at its
-- slot; an input object built into the member's class; an enum value as the constant of its name where
-- the member takes values of a Java enum, the class it takes one value as declaring enum constants
-- among the classes the graph read; and as it arrives otherwise. The container from the member's
-- declared type as a parameter's is: an array, a set, a list where it takes many, else one value.
SELECT bm.graph_name,
       bm.coordinate,
       bm.bound,
       'MEMBER',
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_binding_claim x
                         WHERE x.graph_name = lo.graph_name AND x.coordinate = lo.element_coordinate
                           AND x.kind = 'NODE_ID') THEN 'NODE_ID_RECORD'
            WHEN it.type_kind = 'INPUT_OBJECT'
             AND EXISTS (SELECT 1 FROM graphitron_occurrence_built_class bc
                          WHERE bc.graph_name = bm.graph_name AND bc.coordinate = bm.coordinate) THEN 'BUILT'
            WHEN it.type_kind = 'ENUM' AND COALESCE(ws.delivery, 'DIRECT') <> 'WRAPPED'
             AND EXISTS (SELECT 1 FROM code_classpath_class g
                           JOIN code_enum_constant k
                             ON k.source_name = g.source_name AND k.class_name = g.class_name
                          WHERE g.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                            AND g.class_name = COALESCE(ws.element_class, ws.erased_class))
            THEN 'ENUM_VALUE_OF'
            ELSE 'AS_SENT' END,
       CASE WHEN EXISTS (SELECT 1 FROM code_write_slot_array wa
                          WHERE wa.source_name = ws.source_name AND wa.class_name = ws.class_name
                            AND wa.method_name = ws.method_name AND wa.descriptor = ws.descriptor
                            AND wa.position = ws.position) THEN 'ARRAY'
            WHEN ws.erased_class = 'java.util.Set' THEN 'SET'
            WHEN ws.delivery = 'MANY' THEN 'LIST'
            ELSE 'SINGLE' END,
       CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_binding_member bm
  JOIN code_write_slot ws
    ON ws.source_name = bm.slot_source_name AND ws.class_name = bm.class_name
   AND ws.method_name = bm.slot_method_name AND ws.descriptor = bm.slot_descriptor
   AND ws.position = bm.slot_position
  JOIN graphitron_occurrence lo ON lo.graph_name = bm.graph_name AND lo.coordinate = bm.coordinate
  JOIN graphitron_occurrence_input_type it ON it.graph_name = bm.graph_name AND it.coordinate = bm.coordinate
 WHERE bm.graph_name = ?1
UNION ALL
-- At a routine step's parameter: a node id decoded into its record, as
-- graphitron_occurrence_node_id_slot_step_parameter states its slot; an enum value as the constant of
-- its name where the parameter takes values of a Java enum, the binding type the catalog states at the
-- step routine's parameter, one value or an array of a class the graph read that declares enum
-- constants, as a root routine's parameter is judged; and as it arrives otherwise. The container is
-- an array where the parameter takes many, else one value.
SELECT bs.graph_name,
       bs.coordinate,
       bs.bound,
       'STEP_PARAMETER',
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot_step_parameter ns
                         WHERE ns.graph_name = bs.graph_name AND ns.step_coordinate = bs.step_coordinate
                           AND ns.target_type = bs.target_type AND ns.position = bs.position
                           AND ns.parameter_position = bs.parameter_position) THEN 'NODE_ID_RECORD'
            WHEN it.type_kind = 'ENUM'
             AND EXISTS (SELECT 1 FROM code_classpath_class g
                           JOIN code_enum_constant k
                             ON k.source_name = g.source_name AND k.class_name = g.class_name
                          WHERE g.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                            AND g.class_name = sp.element_class)
            THEN 'ENUM_VALUE_OF'
            ELSE 'AS_SENT' END,
       CASE WHEN sp.delivery = 'MANY' THEN 'ARRAY' ELSE 'SINGLE' END,
       CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_binding_step_parameter bs
  JOIN graphitron_join_path_step_routine sr
    ON sr.graph_name = bs.graph_name AND sr.coordinate = bs.step_coordinate AND sr.target_type = bs.target_type
   AND sr.position = bs.position
  JOIN sql_routine_parameter sp
    ON sp.source_name = sr.routine_source_name AND sp.table_schema = sr.table_schema
   AND sp.routine_name = sr.routine_name AND sp.position = bs.parameter_position
  LEFT JOIN graphitron_occurrence_input_type it ON it.graph_name = bs.graph_name AND it.coordinate = bs.coordinate
 WHERE bs.graph_name = ?1
