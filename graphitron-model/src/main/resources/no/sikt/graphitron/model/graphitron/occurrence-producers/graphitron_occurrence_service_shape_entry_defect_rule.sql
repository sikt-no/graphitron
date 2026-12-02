-- Service shape defect rule: the rows the occurrence-producers stage writes into graphitron_entry_defect.
-- A @service whose field returns a connection, at the field: the service answers rows and graphitron
-- would page them, which is not generated for a service yet, so it is refused until then.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_CONNECTION_UNSUPPORTED' AS code,
       CAST(NULL AS VARCHAR) AS detail,
       'occurrence-producers' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_result r ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND r.shape = 'CONNECTION'
UNION ALL
-- A @service under an object whose rows may be any of several participants, at the field: its parents'
-- answers would be lifted participant by participant, which is generated for a root call only, so it
-- is refused until then. An outcome, whose members are the call's success and its errors, is no such
-- answer, and a union is refused for a service of its own.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_CHILD_POLYMORPHIC_UNSUPPORTED',
       CAST(NULL AS VARCHAR),
       'occurrence-producers',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND p.start = 'CHILD'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant pt
                WHERE pt.graph_name = p.graph_name AND pt.coordinate = p.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_outcome po
                    WHERE po.graph_name = f.graph_name AND po.type_name = f.type_name
                      AND po.field_name = f.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_type t
                    WHERE t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'UNION')
UNION ALL
-- A @service whose field answers a union, at the field: a Java method declares one result type, and
-- no Java type is a union of others, so what the method answers says nothing of which member it is.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_UNION_RETURN',
       CAST(NULL AS VARCHAR),
       'occurrence-producers',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND t.kind = 'UNION'
UNION ALL
-- A @service whose outcome claims validation, under an object or answering participants on tables of
-- their own, at the field: the arguments its call builds are validated once per fetch of a root call
-- lifting onto at most one table, so it is refused elsewhere until validation is generated there.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_CHILD_VALIDATION_UNSUPPORTED',
       CAST(NULL AS VARCHAR),
       'occurrence-producers',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE'
   AND (p.start = 'CHILD'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_participant pt
                    WHERE pt.graph_name = p.graph_name AND pt.coordinate = p.coordinate
                      AND pt.recognized_by = 'TABLE'))
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_service v
                WHERE v.graph_name = p.graph_name AND v.coordinate = p.coordinate AND v.validates)
UNION ALL
-- A @service of a nesting type reached from more than one place, at the field: the field has one
-- fetcher, and each place it is reached from is a producer of its own, so it is refused until a
-- fetcher serving several occurrences is generated.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_SEVERAL_OCCURRENCES_UNSUPPORTED',
       CAST(NULL AS VARCHAR),
       'occurrence-producers',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer p2
                 JOIN graphitron_occurrence o2 ON o2.graph_name = p2.graph_name AND o2.coordinate = p2.coordinate
                WHERE p2.graph_name = p.graph_name AND p2.kind = 'SERVICE'
                  AND o2.element_coordinate = o.element_coordinate AND o2.coordinate <> o.coordinate)
UNION ALL
-- A child @service whose batch the frame cannot hand keys to or read an answer from, at the field:
-- its keys taken in no container delivering many, or as a jOOQ Result of the key's own records or
-- rows rather than the parent's table records; its answer neither a Map by key nor a List or Result
-- in the keys' order, or such a List under keys taken as a Set, which gives the service no order to
-- answer in. The detail says which side.
SELECT DISTINCT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_BATCH_SHAPE_UNSUPPORTED',
       CASE WHEN mp.erased_class NOT IN ('java.util.Set', 'java.util.List', 'java.util.Collection', 'org.jooq.Result')
                 OR mp.erased_class = 'org.jooq.Result' AND REGEXP_LIKE(mp.element_class, '^org\.jooq\.(Record|Row)[0-9]+$')
            THEN 'keys' ELSE 'answer' END,
       'occurrence-producers',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = p.graph_name AND cp.coordinate = p.coordinate AND cp.fill = 'SOURCE' AND cp.call_kind = 'SERVICE'
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = cp.graph_name AND cm.coordinate = cp.coordinate AND cm.call = cp.call
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor AND mp.position = cp.position
  JOIN code_method m
    ON m.source_name = cm.method_source_name AND m.class_name = cm.method_class_name
   AND m.method_name = cm.method_name AND m.descriptor = cm.method_descriptor
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND p.start = 'CHILD'
   AND (mp.erased_class NOT IN ('java.util.Set', 'java.util.List', 'java.util.Collection', 'org.jooq.Result')
        OR mp.erased_class = 'org.jooq.Result' AND REGEXP_LIKE(mp.element_class, '^org\.jooq\.(Record|Row)[0-9]+$')
        OR COALESCE(m.result_erased_class, '') NOT IN ('java.util.Map', 'java.util.List', 'org.jooq.Result')
        OR m.result_erased_class IN ('java.util.List', 'org.jooq.Result') AND mp.erased_class = 'java.util.Set')
