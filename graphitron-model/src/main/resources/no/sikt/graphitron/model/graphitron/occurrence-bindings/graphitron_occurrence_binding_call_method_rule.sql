-- The method each @condition or @externalField call of the kind ?3 makes, the candidate it pinned:
-- the stage's own share of graphitron_occurrence_call_method, whose service calls the
-- occurrence-producers stage writes from the view graphitron_occurrence_call_method_rule. A call pins
-- the way that view pins a service call.
-- A call with one candidate pins it, filled or not, so a parameter nothing fills is that method's
-- defect rather than no call at all.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.call_kind,
       c.method_source_name,
       c.method_class_name,
       c.method_name,
       c.method_descriptor,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call_candidate c
 WHERE c.graph_name = ?1 AND c.call_kind = ?3
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_candidate o
                    WHERE o.graph_name = c.graph_name AND o.coordinate = c.coordinate
                      AND o.call = c.call AND o.method_descriptor <> c.method_descriptor)
UNION ALL
-- A call with several pins the one candidate every position of which a fill reaches.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.call_kind,
       c.method_source_name,
       c.method_class_name,
       c.method_name,
       c.method_descriptor,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call_candidate c
 WHERE c.graph_name = ?1 AND c.call_kind = ?3
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_call_candidate o
                WHERE o.graph_name = c.graph_name AND o.coordinate = c.coordinate
                  AND o.call = c.call AND o.method_descriptor <> c.method_descriptor)
   AND NOT EXISTS (SELECT 1 FROM code_method_parameter p
                    WHERE p.source_name = c.method_source_name AND p.class_name = c.method_class_name
                      AND p.method_name = c.method_name AND p.descriptor = c.method_descriptor
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_candidate_fill r
                                       WHERE r.graph_name = c.graph_name AND r.coordinate = c.coordinate
                                         AND r.call = c.call
                                         AND r.method_source_name = c.method_source_name
                                         AND r.method_class_name = c.method_class_name
                                         AND r.method_name = c.method_name
                                         AND r.method_descriptor = c.method_descriptor
                                         AND r.position = p.position))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_candidate o
                    WHERE o.graph_name = c.graph_name AND o.coordinate = c.coordinate
                      AND o.call = c.call AND o.method_descriptor <> c.method_descriptor
                      AND NOT EXISTS (SELECT 1 FROM code_method_parameter p
                                       WHERE p.source_name = o.method_source_name AND p.class_name = o.method_class_name
                                         AND p.method_name = o.method_name AND p.descriptor = o.method_descriptor
                                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_candidate_fill r
                                                          WHERE r.graph_name = o.graph_name AND r.coordinate = o.coordinate
                                                            AND r.call = o.call
                                                            AND r.method_source_name = o.method_source_name
                                                            AND r.method_class_name = o.method_class_name
                                                            AND r.method_name = o.method_name
                                                            AND r.method_descriptor = o.method_descriptor
                                                            AND r.position = p.position)))
