-- Candidate fill rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_candidate_fill.
-- A parameter with one written fill takes it.
SELECT w.graph_name,
       w.coordinate,
       w.call,
       w.method_source_name,
       w.method_class_name,
       w.method_name,
       w.method_descriptor,
       w.position,
       w.parameter_name,
       w.fill,
       w.landing_coordinate,
       w.context_key,
       w.session_member,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call_parameter_written w
 WHERE w.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_written o
                    WHERE o.graph_name = w.graph_name AND o.coordinate = w.coordinate
                      AND o.call = w.call AND o.method_source_name = w.method_source_name
                      AND o.method_class_name = w.method_class_name AND o.method_name = w.method_name
                      AND o.method_descriptor = w.method_descriptor AND o.position = w.position
                      AND (o.fill <> w.fill OR o.fill_value <> w.fill_value))
UNION
-- A parameter nothing written names is inferred, in this order: the jOOQ context by its type, then
-- an argument of the call by the parameter's name, then the call's source by a collection's shape
-- where the call has one, then an argument by type. A parameter a pair names is the pair's to fill
-- even where the pair fills nothing, so a pair whose path does not land is the pair's defect and no
-- inference stands in.
SELECT s.graph_name,
       s.coordinate,
       s.call,
       s.method_source_name,
       s.method_class_name,
       s.method_name,
       s.method_descriptor,
       p.position,
       p.parameter_name,
       CASE WHEN p.role IN ('DSL_CONTEXT', 'CONFIGURATION') THEN 'DSL_CONTEXT'
            WHEN a.coordinate IS NOT NULL THEN 'ARGUMENT'
            ELSE 'SOURCE' END,
       CASE WHEN p.role NOT IN ('DSL_CONTEXT', 'CONFIGURATION') THEN a.coordinate END,
       CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR),
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_call_candidate s
  JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
  JOIN code_method_parameter p
    ON p.source_name = s.method_source_name AND p.class_name = s.method_class_name
   AND p.method_name = s.method_name AND p.descriptor = s.method_descriptor
  -- The call's own argument of the parameter's name, one step below the call.
  LEFT JOIN graphitron_occurrence a
    ON a.graph_name = s.graph_name AND a.parent_coordinate = s.coordinate
   AND a.name = p.parameter_name AND a.kind = 'FIELD_ARGUMENT'
 WHERE s.graph_name = ?1 AND s.call_kind = 'SERVICE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pr
                    WHERE pr.graph_name = s.graph_name AND pr.coordinate = o.element_coordinate
                      AND pr.directive_name = 'service' AND pr.owner = 'service'
                      AND pr.target_name = p.parameter_name AND pr.target_kind = 'NAME')
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_context_key k
                    WHERE k.graph_name = s.graph_name AND k.coordinate = o.element_coordinate
                      AND k.directive_name = 'service' AND k.owner = 'service'
                      AND k.parameter_name = p.parameter_name AND k.written_once)
   AND (p.role IN ('DSL_CONTEXT', 'CONFIGURATION') OR a.coordinate IS NOT NULL
        -- A child producer's call has a source, whose keys fill a collection: one delivering many, or
        -- a collection whose element is left unbounded or raw, which the capture delivers as the
        -- collection itself, a container delivering many, and SERVICE_SOURCES_NOT_KEYS then refuses
        -- for what it is rather than as a call with no source.
        OR ((p.delivery = 'MANY'
             OR p.delivery = 'DIRECT'
                AND EXISTS (SELECT 1 FROM code_delivery_container dc
                             WHERE dc.container_class = p.element_class AND dc.multiplies))
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                         WHERE pp.graph_name = s.graph_name AND pp.coordinate = s.coordinate
                           AND s.call = 'producer' AND pp.start = 'CHILD')))
UNION
-- Last, by type: a parameter and an argument that are each other's only candidate. An argument is
-- one step below its call, so the call's occurrence is the argument's parent and leads the lookup.
SELECT c.graph_name,
       c.coordinate,
       c.call,
       c.method_source_name,
       c.method_class_name,
       c.method_name,
       c.method_descriptor,
       c.position,
       c.parameter_name,
       'ARGUMENT',
       c.argument_coordinate,
       CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR),
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_call_parameter_candidate c
 WHERE c.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_candidate o
                    WHERE o.graph_name = c.graph_name AND o.coordinate = c.coordinate
                      AND o.call = c.call AND o.method_source_name = c.method_source_name
                      AND o.method_class_name = c.method_class_name AND o.method_name = c.method_name
                      AND o.method_descriptor = c.method_descriptor
                      AND o.position = c.position AND o.argument_coordinate <> c.argument_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_candidate o
                    WHERE o.graph_name = c.graph_name AND o.coordinate = c.coordinate
                      AND o.call = c.call AND o.method_source_name = c.method_source_name
                      AND o.method_class_name = c.method_class_name AND o.method_name = c.method_name
                      AND o.method_descriptor = c.method_descriptor
                      AND o.argument_coordinate = c.argument_coordinate AND o.position <> c.position)
