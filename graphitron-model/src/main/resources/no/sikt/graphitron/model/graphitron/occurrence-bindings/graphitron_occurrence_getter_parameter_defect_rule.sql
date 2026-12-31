-- A getter call's parameter defects, written by occurrence-bindings once the getter calls' fills
-- and their value slots are. A parameter declared as graphql.schema.DataFetchingEnvironment, which
-- graphitron does not hand to code of yours.
SELECT dp.graph_name,
       dp.coordinate,
       dp.call,
       dp.call_kind,
       dp.position,
       dp.parameter_name,
       'DATA_FETCHING_ENVIRONMENT_PARAMETER' AS code
  FROM graphitron_occurrence_call_declared_parameter dp
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = dp.graph_name AND cm.coordinate = dp.coordinate AND cm.call = dp.call
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
   AND mp.position = dp.position
 WHERE dp.graph_name = ?1 AND dp.call_kind = 'GETTER' AND mp.role = 'ENVIRONMENT'
UNION ALL
-- A parameter no argument of the field names: a value parameter is filled by its name, never by its
-- type alone, and one whose class was compiled without -parameters has no name to be filled by.
SELECT p.graph_name,
       p.coordinate,
       p.call,
       p.call_kind,
       p.position,
       p.parameter_name,
       CASE WHEN p.parameter_name IS NULL THEN 'PARAMETER_NAMES_MISSING' ELSE 'PARAMETER_UNFILLED' END
  FROM graphitron_occurrence_call_declared_parameter p
 WHERE p.graph_name = ?1 AND p.call_kind = 'GETTER'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter c
                    WHERE c.graph_name = p.graph_name AND c.coordinate = p.coordinate
                      AND c.call = p.call AND c.position = p.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_method cm
                      JOIN code_method_parameter mp
                        ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
                       AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
                    WHERE cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate
                      AND cm.call = p.call AND mp.position = p.position AND mp.role = 'ENVIRONMENT')
UNION ALL
-- A parameter an argument fills that what the argument delivers does not fit, as
-- graphitron_occurrence_value_slot states it, on a @service parameter's terms.
SELECT DISTINCT vp.graph_name,
       cp.coordinate,
       cp.call,
       cp.call_kind,
       cp.position,
       cp.parameter_name,
       'PARAMETER_MISMATCH'
  FROM graphitron_occurrence_value_slot_parameter vp
  JOIN graphitron_occurrence_value_slot vs
    ON vs.graph_name = vp.graph_name AND vs.coordinate = vp.coordinate AND vs.slot = vp.slot
   AND vs.kind = vp.kind AND vs.stated_by = vp.stated_by
  JOIN graphitron_occurrence_call_declared_parameter cp
    ON cp.graph_name = vp.graph_name AND cp.coordinate = vp.call_coordinate AND cp.call = vp.call
   AND cp.position = vp.position
 WHERE vp.graph_name = ?1 AND vp.stated_by = 'GETTER' AND NOT vs.fits
