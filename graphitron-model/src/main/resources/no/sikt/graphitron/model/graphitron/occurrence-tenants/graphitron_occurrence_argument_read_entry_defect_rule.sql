-- Argument read defect rule: an argument or input field nothing reads, the rows the occurrence-tenants
-- stage writes into graphitron_entry_defect once the taken fact is written. For example an argument of a
-- @service field its method takes no parameter for gives one ARGUMENT_UNBOUND row at the argument.
-- An argument of a @service field or of a routine write nothing takes, at the argument: a service
-- composes with no filter, and a routine write's re-read is keyed rather than filtered, so an argument
-- nothing takes, itself or anything under it (graphitron_occurrence_taken), has nowhere to go. Raised
-- here, where the taken fact is written, and only where the service's method or the routine resolved,
-- an unresolved one being its reference's or its element's defect. The arguments graphitron reads itself, an
-- @orderBy and a connection's page arguments, are taken by it; the ones expansion mints are written
-- nowhere and so are not reached.
SELECT DISTINCT o.graph_name, el.source_name, el.source_line, el.source_column,
       'ARGUMENT_UNBOUND' AS code, CAST(NULL AS VARCHAR) AS detail, 'occurrence-tenants' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence po ON po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = po.graph_name AND p.coordinate = po.coordinate AND p.kind IN ('SERVICE', 'ROUTINE')
  JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD_ARGUMENT'
   AND (p.kind = 'SERVICE'
        AND EXISTS (SELECT 1 FROM graphitron_occurrence_call_method m
                     WHERE m.graph_name = po.graph_name AND m.coordinate = po.coordinate AND m.call = 'producer')
        OR p.kind = 'ROUTINE' AND p.start = 'ROOT'
                AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_routine pr
                             WHERE pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate)
                AND EXISTS (SELECT 1 FROM graphitron_occurrence wo
                              JOIN graphitron_field wf
                                ON wf.graph_name = wo.graph_name AND wf.coordinate = wo.element_coordinate
                              JOIN graphql_root_operation ro
                                ON ro.graph_name = wf.graph_name AND ro.type_name = wf.type_name
                               AND ro.operation = 'MUTATION'
                             WHERE wo.graph_name = p.graph_name AND wo.coordinate = p.coordinate))
   -- Taken by what a call or graphitron reads: a parameter, the tenant, an @outbox key, the ordering
   -- or the page.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence_taken t
                       ON t.graph_name = s.graph_name AND t.coordinate = s.coordinate
                      AND t.taken_by IN ('PARAMETER', 'TENANT', 'OUTBOX', 'ORDER', 'PAGE')
                    WHERE s.graph_name = o.graph_name AND s.step_coordinate = o.coordinate)
UNION ALL
-- An input field under an argument of a @service field or of a routine write that the argMapping paths
-- taking the argument leave behind, at the input field: something under the argument is taken, by a dotted
-- path, but nothing takes this field or anything inside it, and no step above it takes it whole.
-- Reported once, at the outermost such field: its parent has something under it taken. A field
-- whose input object is built into a class or a record is judged member by member, MEMBER_UNKNOWN's.
SELECT DISTINCT o.graph_name, el.source_name, el.source_line, el.source_column,
       'ARGUMENT_UNBOUND', CAST(NULL AS VARCHAR), 'occurrence-tenants', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence a ON a.graph_name = o.graph_name AND a.coordinate = o.argument_coordinate
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = a.graph_name AND p.coordinate = a.parent_coordinate AND p.kind IN ('SERVICE', 'ROUTINE')
  JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'INPUT_FIELD'
   AND (p.kind = 'SERVICE'
        AND EXISTS (SELECT 1 FROM graphitron_occurrence_call_method m
                     WHERE m.graph_name = p.graph_name AND m.coordinate = p.coordinate AND m.call = 'producer')
        OR p.kind = 'ROUTINE' AND p.start = 'ROOT'
                AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_routine pr
                             WHERE pr.graph_name = p.graph_name AND pr.coordinate = p.coordinate)
                AND EXISTS (SELECT 1 FROM graphitron_occurrence wo
                              JOIN graphitron_field wf
                                ON wf.graph_name = wo.graph_name AND wf.coordinate = wo.element_coordinate
                              JOIN graphql_root_operation ro
                                ON ro.graph_name = wf.graph_name AND ro.type_name = wf.type_name
                               AND ro.operation = 'MUTATION'
                             WHERE wo.graph_name = p.graph_name AND wo.coordinate = p.coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_built_class bc
                    WHERE bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate)
   -- Nothing at or under it is taken.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence_taken t
                       ON t.graph_name = s.graph_name AND t.coordinate = s.coordinate
                      AND t.taken_by IN ('PARAMETER', 'TENANT', 'OUTBOX', 'ORDER', 'PAGE')
                    WHERE s.graph_name = o.graph_name AND s.step_coordinate = o.coordinate)
   -- No step above it takes it whole.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence_taken t
                       ON t.graph_name = s.graph_name AND t.coordinate = s.step_coordinate
                      AND t.taken_by IN ('PARAMETER', 'TENANT', 'OUTBOX', 'ORDER', 'PAGE')
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate
                      AND s.step_coordinate <> o.coordinate)
   -- The outermost: its parent has something under it taken.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                 JOIN graphitron_occurrence_taken t
                   ON t.graph_name = s.graph_name AND t.coordinate = s.coordinate
                  AND t.taken_by IN ('PARAMETER', 'TENANT', 'OUTBOX', 'ORDER', 'PAGE')
                WHERE s.graph_name = o.graph_name AND s.step_coordinate = o.parent_coordinate)
UNION ALL
-- An argument or input field an overriding condition suppresses the predicate of that nothing reads,
-- at the slot: the condition stands in for its column's predicate, and no parameter of any condition
-- or call takes it, itself or anything under it, nor does its own @condition or the tenant. Reported
-- once, at the outermost such slot: an argument, or a field whose parent has something under it
-- taken. A slot whose input object is built into a class or record is judged member by member,
-- MEMBER_UNKNOWN's.
SELECT DISTINCT o.graph_name, el.source_name, el.source_line, el.source_column,
       'ARGUMENT_UNBOUND', CAST(NULL AS VARCHAR), 'occurrence-tenants', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_overridden ov ON ov.graph_name = o.graph_name AND ov.coordinate = o.coordinate
  JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_built_class bc
                    WHERE bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate)
   -- Nothing at or under it is taken.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence_taken t
                       ON t.graph_name = s.graph_name AND t.coordinate = s.coordinate
                    WHERE s.graph_name = o.graph_name AND s.step_coordinate = o.coordinate)
   -- No step above it takes it whole.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence_taken t
                       ON t.graph_name = s.graph_name AND t.coordinate = s.step_coordinate
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate
                      AND s.step_coordinate <> o.coordinate)
   -- The outermost: an argument, or a field whose parent has something under it taken.
   AND (o.kind = 'FIELD_ARGUMENT'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence_taken t
                       ON t.graph_name = s.graph_name AND t.coordinate = s.coordinate
                    WHERE s.graph_name = o.graph_name AND s.step_coordinate = o.parent_coordinate))
UNION ALL
-- An input field nothing takes, under the class its input object is built into (Alf, 2026-11-17):
-- neither it nor anything inside it is taken (graphitron_occurrence_taken), a member of that class
-- by the name the class matches on, exactly, case included, among them. Its value would reach
-- nothing. Reported once, at the outermost such field: a nested input object none of whose fields
-- is taken is the misspelt member, and its fields are not reported. A list of input objects is
-- GROUPING_LIST's, and an input object closing a cycle INPUT_CYCLE_EXPANDED's. Here, where the taken
-- fact is written; at the input field, the detail the class.
SELECT o.graph_name, el.source_name, el.source_line, el.source_column,
       'MEMBER_UNKNOWN', MIN(pr.class_name), 'occurrence-tenants', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
  JOIN graphitron_occurrence_built_class pr
    ON pr.graph_name = o.graph_name AND pr.coordinate = o.parent_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'INPUT_FIELD'
   AND NOT (t.kind = 'INPUT_OBJECT' AND f.is_list)
   AND pr.record_table IS NULL
   AND pr.constructible
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                     JOIN graphitron_occurrence_taken tk
                       ON tk.graph_name = s.graph_name AND tk.coordinate = s.coordinate
                    WHERE s.graph_name = o.graph_name AND s.step_coordinate = o.coordinate)
   -- The outermost only: a field whose parent is itself a grouping nothing at or under takes is
   -- reported at that grouping. The grouping's own member does not count here.
   AND NOT (pr.declared_via = 'GROUPING'
            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step s
                              JOIN graphitron_occurrence_taken tk
                                ON tk.graph_name = s.graph_name AND tk.coordinate = s.coordinate
                             WHERE s.graph_name = o.graph_name AND s.step_coordinate = o.parent_coordinate
                               AND NOT (s.coordinate = o.parent_coordinate AND tk.taken_by = 'MEMBER')))
   AND NOT (t.kind = 'INPUT_OBJECT'
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_chain ch
                         WHERE ch.graph_name = o.graph_name AND ch.coordinate = o.coordinate
                           AND ch.type_name = f.named_type))
 GROUP BY o.graph_name, el.source_name, el.source_line, el.source_column
