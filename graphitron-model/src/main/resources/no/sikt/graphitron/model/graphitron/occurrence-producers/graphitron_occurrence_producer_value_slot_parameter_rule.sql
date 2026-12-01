-- Where each parameter of a service's or a root routine's call, ?4, of the kind ?3 takes its value:
-- graphitron_occurrence_producer_value_slot_rule's query with the select list cut to the parameter's
-- columns, written once the places are, since it references its place.
WITH place (graph_name, coordinate, slot, kind, stated_by, call_coordinate, call, position, bound,
            element_class, takes_many) AS (
  SELECT cp.graph_name, cp.landing_coordinate, cp.coordinate || ' ' || cp.call || ' ' || cp.position,
         'PARAMETER', cp.call_kind, cp.coordinate, cp.call, cp.position, CAST(NULL AS VARCHAR),
         COALESCE(mp.element_class, mp.erased_class, mp.parameter_type), COALESCE(mp.delivery, '') = 'MANY'
    FROM graphitron_occurrence_call_parameter cp
    JOIN graphitron_occurrence_call_method cm
      ON cm.graph_name = cp.graph_name AND cm.coordinate = cp.coordinate AND cm.call = cp.call
    JOIN code_method_parameter mp
      ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
     AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
     AND mp.position = cp.position
   WHERE cp.graph_name = ?1 AND cp.call_kind = 'SERVICE' AND cp.call_kind = ?4 AND cp.fill = 'ARGUMENT'
     AND mp.parameter_type NOT LIKE '%[]'
  UNION ALL
  SELECT cp.graph_name, cp.landing_coordinate, cp.coordinate || ' ' || cp.call || ' ' || cp.position,
         'PARAMETER', cp.call_kind, cp.coordinate, cp.call, cp.position, CAST(NULL AS VARCHAR),
         sp.element_class, sp.delivery = 'MANY'
    FROM graphitron_occurrence_call_parameter cp
    JOIN graphitron_occurrence_producer_routine pr
      ON pr.graph_name = cp.graph_name AND pr.coordinate = cp.coordinate
    JOIN sql_routine_parameter sp
      ON sp.source_name = pr.routine_source_name AND sp.table_schema = pr.table_schema
     AND sp.routine_name = pr.routine_name AND sp.position = cp.position
   WHERE cp.graph_name = ?1 AND cp.call_kind = 'ROUTINE' AND cp.call_kind = ?4 AND cp.fill = 'ARGUMENT'
  UNION ALL
  SELECT bm.graph_name, bm.coordinate, bm.bound, 'MEMBER', bm.stated_by, CAST(NULL AS VARCHAR),
         CAST(NULL AS VARCHAR), CAST(NULL AS INT), bm.bound,
         COALESCE(ws.element_class, ws.erased_class, ws.slot_type), COALESCE(ws.delivery, '') = 'MANY'
    FROM graphitron_occurrence_binding_member bm
    JOIN code_write_slot ws
      ON ws.source_name = bm.slot_source_name AND ws.class_name = bm.class_name
     AND ws.method_name = bm.slot_method_name AND ws.descriptor = bm.slot_descriptor
     AND ws.position = bm.slot_position
   WHERE bm.graph_name = ?1 AND bm.stated_by = 'SERVICE' AND bm.stated_by = ?4 AND ws.slot_type NOT LIKE '%[]'
),
arriving (graph_name, coordinate, slot, kind, stated_by, call_coordinate, call, position, bound,
          element_class, takes_many, type_name, is_list, component_class) AS (
  SELECT pl.graph_name, pl.coordinate, pl.slot, pl.kind, pl.stated_by, pl.call_coordinate, pl.call,
         pl.position, pl.bound, pl.element_class, pl.takes_many, it.type_name, it.is_list,
         -- The class of the generated scalar's component a parameter's pair names past it.
         -- One pair fills a parameter; two are the parameter's own defect, and the class is then either.
         (SELECT MAX(gc.java_class)
            FROM graphitron_occurrence_call_parameter_pair pp
            JOIN graphitron_argmapping_landing l
              ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
             AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal AND l.owner = pp.owner
             AND l.target_kind = pp.target_kind AND l.target_name = pp.target_name
             AND l.call_coordinate = pp.coordinate
            JOIN graphitron_generated_scalar_component gc
              ON gc.kind = l.component_kind AND gc.component = l.trailing_name
           WHERE pp.graph_name = pl.graph_name AND pp.coordinate = pl.call_coordinate AND pp.call = pl.call
             AND pp.position = pl.position)
    FROM place pl
    JOIN graphitron_occurrence lo ON lo.graph_name = pl.graph_name AND lo.coordinate = pl.coordinate
    JOIN graphitron_occurrence_input_type it
      ON it.graph_name = lo.graph_name AND it.coordinate = lo.coordinate
   -- A routine takes no input object, whatever its parameter's class: the routine rule's own arm.
   WHERE pl.graph_name = ?1 AND NOT (pl.stated_by = 'ROUTINE' AND it.type_kind = 'INPUT_OBJECT')
     AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                      WHERE x.graph_name = lo.graph_name AND x.coordinate = lo.element_coordinate
                        AND x.kind = 'NODE_ID')
)
SELECT a.graph_name,
       a.call_coordinate,
       a.call,
       a.position,
       a.coordinate,
       a.kind,
       a.stated_by,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM arriving a
 WHERE a.graph_name = ?1 AND a.kind = ?3 AND a.stated_by = ?4
   AND (a.component_class IS NOT NULL
    OR EXISTS (SELECT 1 FROM graphitron_type_arrival ar
                WHERE ar.graph_name = a.graph_name AND ar.type_name = a.type_name
                  AND ar.arrival_kind <> 'UNTYPED'))
