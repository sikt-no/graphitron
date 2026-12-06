-- Call-parameter rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter.
-- What fills each parameter of each service call, once the call has pinned its method. Each arm reads
-- the method the call pinned, m, the call itself, oc, whose application's key finds what the author
-- wrote, and the call's declared parameters, p; an argument's fill carries the table whose generated
-- record the parameter takes, itself or as its element type, graphitron_call_parameter_table's RECORD
-- fit, and how the argument is coerced.
-- What an author writes for a parameter fills it where it is the one thing written for it: a
-- parameter written twice is PARAMETER_FILLED_TWICE, stored before the fills, and filled by neither.
-- $session, or one member of it, named by a pair.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, p.parameter_name,
       CASE WHEN w.bound_to = '$session' THEN 'SESSION' ELSE 'SESSION_MEMBER' END AS fill,
       CAST(NULL AS VARCHAR) AS landing_coordinate, CAST(NULL AS VARCHAR) AS context_key,
       CASE WHEN w.bound_to <> '$session' THEN SUBSTRING(w.bound_to, 10) END AS session_member,
       CAST(NULL AS VARCHAR) AS record_source_name, CAST(NULL AS VARCHAR) AS record_schema,
       CAST(NULL AS VARCHAR) AS record_table, CAST(NULL AS VARCHAR) AS record_source_ref,
       CAST(NULL AS VARCHAR) AS record_schema_ref, CAST(NULL AS VARCHAR) AS record_table_ref,
       CAST(NULL AS VARCHAR) AS extraction, CAST(NULL AS VARCHAR) AS value_class
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN graphitron_argmapping_pair w
    ON w.graph_name = oc.graph_name AND w.coordinate = oc.application_coordinate
   AND w.directive_name = oc.application_directive AND w.ordinal = oc.application_ordinal
   AND w.owner = oc.application_owner AND w.target_kind = 'NAME' AND w.target_name = p.parameter_name
 WHERE m.graph_name = ?1 AND m.call_kind = 'SERVICE'
   AND (w.bound_to = '$session' OR w.bound_to LIKE '$session.%')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_defect d
                    WHERE d.graph_name = m.graph_name AND d.coordinate = m.coordinate AND d.call = m.call
                      AND d.position = p.position AND d.code = 'PARAMETER_FILLED_TWICE')
UNION
-- An argument path a pair names, where it lands under this occurrence of the call.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, p.parameter_name, 'ARGUMENT',
       l.landing_coordinate, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       rt.table_source_name, rt.table_schema, rt.table_name, rt.table_source_name, rt.table_schema,
       rt.table_name, p.extraction, p.element_class
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN graphitron_argmapping_landing l
    ON l.graph_name = oc.graph_name AND l.coordinate = oc.application_coordinate
   AND l.directive_name = oc.application_directive AND l.ordinal = oc.application_ordinal
   AND l.owner = oc.application_owner
   AND l.target_name = p.parameter_name AND l.target_kind = 'NAME' AND l.call_coordinate = oc.coordinate
  LEFT JOIN graphitron_call_parameter_table rt
    ON rt.graph_name = m.graph_name AND rt.fit = 'RECORD'
   AND rt.source_name = m.method_source_name AND rt.class_name = m.method_class_name
   AND rt.method_name = m.method_name AND rt.descriptor = m.method_descriptor AND rt.position = p.position
 WHERE m.graph_name = ?1 AND m.call_kind = 'SERVICE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_defect d
                    WHERE d.graph_name = m.graph_name AND d.coordinate = m.coordinate AND d.call = m.call
                      AND d.position = p.position AND d.code = 'PARAMETER_FILLED_TWICE')
UNION
-- A context key, from a $context pair or a contextArguments element.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, p.parameter_name, 'CONTEXT_KEY',
       CAST(NULL AS VARCHAR), k.context_key, CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN graphitron_call_context_key k
    ON k.graph_name = oc.graph_name AND k.coordinate = oc.application_coordinate
   AND k.directive_name = oc.application_directive AND k.ordinal = oc.application_ordinal
   AND k.owner = oc.application_owner AND k.parameter_name = p.parameter_name AND k.written_once
 WHERE m.graph_name = ?1 AND m.call_kind = 'SERVICE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_defect d
                    WHERE d.graph_name = m.graph_name AND d.coordinate = m.coordinate AND d.call = m.call
                      AND d.position = p.position AND d.code = 'PARAMETER_FILLED_TWICE')
UNION
-- A parameter nothing written names is inferred, in this order: the jOOQ context by its type, then
-- an argument of the call by the parameter's name, then the call's source by a collection's shape
-- where the call has one. A parameter a pair names is the pair's to fill even where the pair fills
-- nothing, so a pair whose path does not land is the pair's defect and no inference stands in. The
-- method's own parameter, cp, says how it delivers.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, p.parameter_name,
       CASE WHEN p.role IN ('DSL_CONTEXT', 'CONFIGURATION') THEN 'DSL_CONTEXT'
            WHEN a.argument_coordinate IS NOT NULL THEN 'ARGUMENT'
            ELSE 'SOURCE' END,
       CASE WHEN p.role NOT IN ('DSL_CONTEXT', 'CONFIGURATION') THEN a.argument_coordinate END,
       CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       rt.table_source_name, rt.table_schema, rt.table_name, rt.table_source_name, rt.table_schema,
       rt.table_name,
       CASE WHEN p.role NOT IN ('DSL_CONTEXT', 'CONFIGURATION') AND a.argument_coordinate IS NOT NULL
            THEN p.extraction END,
       CASE WHEN p.role NOT IN ('DSL_CONTEXT', 'CONFIGURATION') AND a.argument_coordinate IS NOT NULL
            THEN p.element_class END
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate AND oc.call = m.call
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN code_method_parameter cp
    ON cp.source_name = m.method_source_name AND cp.class_name = m.method_class_name
   AND cp.method_name = m.method_name AND cp.descriptor = m.method_descriptor AND cp.position = p.position
  -- The argument of the parameter's name the call sees.
  LEFT JOIN graphitron_occurrence_call_argument a
    ON a.graph_name = m.graph_name AND a.coordinate = m.coordinate AND a.call_kind = m.call_kind
   AND EXISTS (SELECT 1 FROM graphitron_occurrence ao
                WHERE ao.graph_name = a.graph_name AND ao.coordinate = a.argument_coordinate
                  AND ao.name = p.parameter_name)
  LEFT JOIN graphitron_call_parameter_table rt
    ON rt.graph_name = m.graph_name AND rt.fit = 'RECORD'
   AND rt.source_name = m.method_source_name AND rt.class_name = m.method_class_name
   AND rt.method_name = m.method_name AND rt.descriptor = m.method_descriptor AND rt.position = p.position
   AND p.role NOT IN ('DSL_CONTEXT', 'CONFIGURATION') AND a.argument_coordinate IS NOT NULL
 WHERE m.graph_name = ?1 AND m.call_kind = 'SERVICE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pr
                    WHERE pr.graph_name = oc.graph_name AND pr.coordinate = oc.application_coordinate
                      AND pr.directive_name = oc.application_directive AND pr.ordinal = oc.application_ordinal
                      AND pr.owner = oc.application_owner
                      AND pr.target_name = p.parameter_name AND pr.target_kind = 'NAME')
   AND NOT EXISTS (SELECT 1 FROM graphitron_call_context_key k
                    WHERE k.graph_name = oc.graph_name AND k.coordinate = oc.application_coordinate
                      AND k.directive_name = oc.application_directive AND k.ordinal = oc.application_ordinal
                      AND k.owner = oc.application_owner
                      AND k.parameter_name = p.parameter_name AND k.written_once)
   AND (p.role IN ('DSL_CONTEXT', 'CONFIGURATION') OR a.argument_coordinate IS NOT NULL
        -- A child producer's call has a source, whose keys fill a collection: one delivering many, or
        -- a collection whose element is left unbounded or raw, which the capture delivers as the
        -- collection itself, a container delivering many, and SERVICE_SOURCES_NOT_KEYS then refuses
        -- for what it is rather than as a call with no source.
        OR ((cp.delivery = 'MANY'
             OR cp.delivery = 'DIRECT'
                AND EXISTS (SELECT 1 FROM code_delivery_container dc
                             WHERE dc.container_class = cp.element_class AND dc.multiplies))
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                         WHERE pp.graph_name = m.graph_name AND pp.coordinate = m.coordinate
                           AND m.call = 'producer' AND pp.start = 'CHILD')))
UNION
-- Last, by type: a parameter and an argument that are each other's only candidate at the method the
-- call pinned.
SELECT m.graph_name, m.coordinate, m.call, m.call_kind, p.position, p.parameter_name, 'ARGUMENT',
       c.argument_coordinate, CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR),
       rt.table_source_name, rt.table_schema, rt.table_name, rt.table_source_name, rt.table_schema,
       rt.table_name, p.extraction, p.element_class
  FROM graphitron_occurrence_call_method m
  JOIN graphitron_occurrence_call_declared_parameter p
    ON p.graph_name = m.graph_name AND p.coordinate = m.coordinate AND p.call = m.call
  JOIN graphitron_occurrence_call_parameter_candidate c
    ON c.graph_name = m.graph_name AND c.coordinate = m.coordinate AND c.call = m.call
   AND c.method_source_name = m.method_source_name AND c.method_class_name = m.method_class_name
   AND c.method_name = m.method_name AND c.method_descriptor = m.method_descriptor
   AND c.position = p.position
  LEFT JOIN graphitron_call_parameter_table rt
    ON rt.graph_name = m.graph_name AND rt.fit = 'RECORD'
   AND rt.source_name = m.method_source_name AND rt.class_name = m.method_class_name
   AND rt.method_name = m.method_name AND rt.descriptor = m.method_descriptor AND rt.position = p.position
 WHERE m.graph_name = ?1 AND m.call_kind = 'SERVICE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_candidate o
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
