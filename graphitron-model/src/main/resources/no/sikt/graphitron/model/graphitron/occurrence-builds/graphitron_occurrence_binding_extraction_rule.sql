-- Binding extraction rule: the rows the occurrence-builds stage writes into
-- graphitron_occurrence_binding_extraction.
-- How the value an argument or input field supplies reaches the call parameter it binds, decided once
-- for every reader of a call's parameters: one generated scalar's component where the binding's pair
-- names one past it; a node id decoded into its record, the parameter taking the key column the pair
-- names past the id or the record or a tuple of the key whole, as graphitron_occurrence_node_id_shape
-- states at the slot, and never the id as sent (Alf, 2026-11-26);
-- an input object built into the class graphitron_occurrence_built_class states; a list copied into
-- the array a routine's parameter takes; a value as the constant of its name where the parameter
-- is a Java enum, a method's by its stated extraction and a routine's where the class its binding
-- type names in the graph declares constants; and as it arrives otherwise. In that order, the first
-- that holds.
SELECT b.graph_name,
       b.coordinate,
       b.bound,
       CASE WHEN al.trailing_name IS NOT NULL THEN 'SCALAR_COMPONENT'
            WHEN ns.coordinate IS NOT NULL THEN 'NODE_ID_RECORD'
            WHEN it.type_kind = 'INPUT_OBJECT'
             AND EXISTS (SELECT 1 FROM graphitron_occurrence_built_class bc
                          WHERE bc.graph_name = b.graph_name AND bc.coordinate = b.coordinate) THEN 'BUILT'
            WHEN sp.delivery = 'MANY' THEN 'LIST_TO_ARRAY'
            WHEN cp.extraction = 'ENUM_VALUE_OF' THEN 'ENUM_CONSTANT'
            ELSE 'AS_SENT' END AS extraction,
       COALESCE(al.trailing_name, kn.column_name) AS component,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_binding_parameter b
  LEFT JOIN graphitron_occurrence_input_type it
    ON it.graph_name = b.graph_name AND it.coordinate = b.coordinate
  LEFT JOIN graphitron_occurrence_call_parameter_pair pp
    ON pp.graph_name = b.graph_name AND pp.coordinate = b.call_coordinate AND pp.call = b.call
   AND pp.position = b.position
  LEFT JOIN graphitron_argmapping_landing al
    ON al.graph_name = pp.graph_name AND al.coordinate = pp.pair_coordinate
   AND al.directive_name = pp.directive_name AND al.ordinal = pp.ordinal AND al.owner = pp.owner
   AND al.target_kind = pp.target_kind AND al.target_name = pp.target_name
   AND al.call_coordinate = pp.coordinate AND al.receives = 'COMPONENT'
  -- The @nodeId slot the parameter is, and the key column its pair names past the id.
  LEFT JOIN graphitron_occurrence_node_id_slot_parameter ns
    ON ns.graph_name = b.graph_name AND ns.call_coordinate = b.call_coordinate AND ns.call = b.call
   AND ns.position = b.position
  LEFT JOIN graphitron_argmapping_landing_key_column lk
    ON lk.graph_name = pp.graph_name AND lk.coordinate = pp.pair_coordinate
   AND lk.directive_name = pp.directive_name AND lk.ordinal = pp.ordinal AND lk.owner = pp.owner
   AND lk.target_kind = pp.target_kind AND lk.target_name = pp.target_name
   AND lk.call_coordinate = pp.coordinate AND lk.landing_coordinate = ns.coordinate
  LEFT JOIN graphitron_occurrence_node_id kn
    ON kn.graph_name = lk.graph_name AND kn.coordinate = lk.landing_coordinate AND kn.bound = lk.bound
   AND kn.position = lk.position
  -- How the call parameter takes its argument, as the stage writing it stated.
  LEFT JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = b.graph_name AND cp.coordinate = b.call_coordinate AND cp.call = b.call
   AND cp.position = b.position
  LEFT JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = b.graph_name AND pr.coordinate = b.call_coordinate AND b.call_kind = 'ROUTINE'
  LEFT JOIN sql_routine_parameter sp
    ON sp.source_name = pr.routine_source_name AND sp.table_schema = pr.table_schema
   AND sp.routine_name = pr.routine_name AND sp.position = b.position
 -- A node id reaches its parameter only where a decode shape fits the slot: the named column's value
 -- where the pair names one, else the record or a tuple of the key taken whole. One no shape fits
 -- has no row, and its refusal is the build defect rule's, which runs after this in the stage.
 WHERE b.graph_name = ?1
   AND (ns.coordinate IS NULL OR al.trailing_name IS NOT NULL
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape sh
                    WHERE sh.graph_name = ns.graph_name AND sh.coordinate = ns.coordinate AND sh.slot = ns.slot
                      AND (sh.decode_shape = 'KEY_VALUE') = (kn.column_name IS NOT NULL)))
