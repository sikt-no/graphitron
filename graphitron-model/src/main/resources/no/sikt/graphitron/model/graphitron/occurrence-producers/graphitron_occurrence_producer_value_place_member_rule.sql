-- The built class members a value that is no node id may land on, and the class arriving at each:
-- the class a member takes one value as, whether it takes many and in what, as the write slot states it. A
-- node id has no place here, and neither has a member set through an array, code_write_slot_array,
-- whose component no rule peels yet.
-- The stage's MEMBER rows of graphitron_occurrence_value_place: the members of the classes a service,
-- write or routine call, ?2, builds, whose @condition members the occurrence-builds stage writes from
-- a file of its own.
SELECT bm.graph_name,
       bm.coordinate,
       'MEMBER' AS kind,
       bm.stated_by,
       CAST(NULL AS VARCHAR) AS call_coordinate,
       CAST(NULL AS VARCHAR) AS call,
       CAST(NULL AS INT) AS position,
       bm.bound,
       COALESCE(ws.element_class, ws.erased_class, ws.slot_type) AS element_class,
       COALESCE(ws.delivery, '') = 'MANY' AS takes_many,
       -- What it gathers its values in, as its declared type states it once.
       t.container,
       CAST(NULL AS VARCHAR) AS component_class
  FROM graphitron_occurrence_binding_member bm
  JOIN code_write_slot ws
    ON ws.source_name = bm.slot_source_name AND ws.class_name = bm.class_name
   AND ws.method_name = bm.slot_method_name AND ws.descriptor = bm.slot_descriptor
   AND ws.position = bm.slot_position
  JOIN code_type t ON t.source_name = ws.source_name AND t.type_name = ws.slot_type
  JOIN graphitron_occurrence lo ON lo.graph_name = bm.graph_name AND lo.coordinate = bm.coordinate
  JOIN graphitron_occurrence_input_type it ON it.graph_name = lo.graph_name AND it.coordinate = lo.coordinate
 WHERE bm.graph_name = ?1 AND bm.stated_by = 'SERVICE' AND bm.stated_by = ?2
   AND NOT EXISTS (SELECT 1 FROM code_write_slot_array wa
                    WHERE wa.source_name = ws.source_name AND wa.class_name = ws.class_name
                      AND wa.method_name = ws.method_name AND wa.descriptor = ws.descriptor
                      AND wa.position = ws.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = lo.graph_name AND x.coordinate = lo.element_coordinate
                      AND x.kind = 'NODE_ID')
