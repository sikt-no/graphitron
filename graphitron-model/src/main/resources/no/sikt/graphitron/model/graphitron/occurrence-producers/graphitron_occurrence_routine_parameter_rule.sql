-- Routine parameter rule: the rows the occurrence-producers stage writes into graphitron_occurrence_call_parameter.
-- What a root @routine's parameters take: the argument its argMapping entry lands on, else the
-- argument named exactly as the parameter, an unmentioned parameter binding as if mapped to its own
-- name. A parameter an entry names but lands nowhere is the entry's defect, so it falls back to no
-- name. A root has no row for $source, so an argument is all a parameter can take.
-- A parameter taking one value of a class the graph read that declares enum constants is handed
-- Enum.valueOf of the argument; any other takes it as sent.
SELECT pr.graph_name,
       pr.coordinate,
       'producer' AS call,
       'ROUTINE' AS call_kind,
       sp.position,
       sp.jooq_name AS parameter_name,
       'ARGUMENT' AS fill,
       COALESCE(l.landing_coordinate, a.coordinate) AS landing_coordinate,
       CAST(NULL AS VARCHAR) AS context_key,
       CAST(NULL AS VARCHAR) AS session_member,
       CAST(NULL AS VARCHAR) AS record_source_name,
       CAST(NULL AS VARCHAR) AS record_schema,
       CAST(NULL AS VARCHAR) AS record_table,
       CAST(NULL AS VARCHAR) AS record_source_ref,
       CAST(NULL AS VARCHAR) AS record_schema_ref,
       CAST(NULL AS VARCHAR) AS record_table_ref,
       CASE WHEN sp.delivery = 'DIRECT'
             AND EXISTS (SELECT 1 FROM code_graph_class g
                           JOIN code_enum_constant k
                             ON k.source_name = g.source_name AND k.class_name = g.class_name
                          WHERE g.graph_name = pr.graph_name AND g.class_name = sp.element_class)
            THEN 'ENUM_VALUE_OF' ELSE 'DIRECT' END AS extraction,
       sp.element_class AS value_class,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer_routine pr
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = pr.graph_name AND p.coordinate = pr.coordinate AND p.start = 'ROOT'
  JOIN graphitron_occurrence o ON o.graph_name = pr.graph_name AND o.coordinate = pr.coordinate
  -- The call, stated before its fills, carries the application it came from.
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = pr.graph_name AND oc.coordinate = pr.coordinate AND oc.call = 'producer'
  JOIN sql_routine_parameter sp
    ON sp.source_name = pr.routine_source_name AND sp.table_schema = pr.table_schema
   AND sp.routine_name = pr.routine_name
  LEFT JOIN graphitron_argmapping_landing l
    ON l.graph_name = pr.graph_name AND l.call_coordinate = pr.coordinate
   AND l.directive_name = oc.application_directive AND l.ordinal = oc.application_ordinal
   AND l.target_kind = 'NAME' AND l.target_name = sp.jooq_name
  LEFT JOIN graphitron_occurrence a
    ON a.graph_name = pr.graph_name AND a.parent_coordinate = pr.coordinate
   AND a.kind = 'FIELD_ARGUMENT' AND a.name = sp.jooq_name
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pp
                    WHERE pp.graph_name = o.graph_name AND pp.coordinate = o.element_coordinate
                      AND pp.directive_name = 'routine' AND pp.target_kind = 'NAME'
                      AND pp.target_name = sp.jooq_name)
 WHERE pr.graph_name = ?1 AND COALESCE(l.landing_coordinate, a.coordinate) IS NOT NULL
