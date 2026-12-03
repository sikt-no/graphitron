-- The @routine that heads a chain: the last one written at a query- or mutation-root field, with the
-- root's operation. An application counts where it names a routine, which is where it has a
-- graphitron_ast_routine_entry.
WITH head (graph_name, type_name, field_name, coordinate, source_name, source_line, source_column,
           operation) AS (
  SELECT r.graph_name, fe.type_name, fe.field_name, r.coordinate, r.source_name, r.source_line,
         r.source_column, ro.operation
    FROM graphql_directive_application r
    JOIN graphitron_ast_routine_entry re
      ON re.graph_name = r.graph_name AND re.source_name = r.source_name
     AND re.source_line = r.source_line AND re.source_column = r.source_column
    JOIN graphql_field_element fe
      ON fe.graph_name = r.graph_name AND fe.coordinate = r.coordinate
    JOIN graphql_root_operation ro
      ON ro.graph_name = fe.graph_name AND ro.type_name = fe.type_name
     AND ro.operation IN ('QUERY', 'MUTATION')
   WHERE r.graph_name = ?1 AND (r.directive_name = 'routine'
     AND r.ordinal = (SELECT MAX(r2.ordinal) FROM graphql_directive_application r2
                        JOIN graphitron_ast_routine_entry re2
                          ON re2.graph_name = r2.graph_name AND re2.source_name = r2.source_name
                         AND re2.source_line = r2.source_line AND re2.source_column = r2.source_column
                       WHERE r2.graph_name = r.graph_name AND r2.coordinate = r.coordinate
                         AND r2.directive_name = 'routine'))
),
-- A root field's first @reference with no @routine written before it. A @routine establishes the
-- table-bound producer a @reference must be part of, and a root field has no source row, so a path
-- written there departs from nothing until a routine written ahead of it gives it one. A @routine
-- written only after the @reference starts its query too late for it, so that @reference is refused
-- as well.
root_reference (graph_name, type_name, field_name, source_name, source_line, source_column) AS (
  SELECT fr.graph_name, fe.type_name, fe.field_name, fr.source_name, fr.source_line, fr.source_column
    FROM graphql_directive_application fr
    JOIN graphitron_ast_reference_entry rf
      ON rf.graph_name = fr.graph_name AND rf.source_name = fr.source_name
     AND rf.source_line = fr.source_line AND rf.source_column = fr.source_column
    JOIN graphql_field_element fe
      ON fe.graph_name = fr.graph_name AND fe.coordinate = fr.coordinate
    JOIN graphql_root_operation ro
      ON ro.graph_name = fe.graph_name AND ro.type_name = fe.type_name
     AND ro.operation IN ('QUERY', 'MUTATION')
   WHERE fr.graph_name = ?1 AND (fr.directive_name = 'reference' AND fr.ordinal = 0
     AND NOT EXISTS (SELECT 1 FROM graphql_directive_application r
                       JOIN graphitron_ast_routine_entry re
                         ON re.graph_name = r.graph_name AND re.source_name = r.source_name
                        AND re.source_line = r.source_line AND re.source_column = r.source_column
                      WHERE r.graph_name = fr.graph_name AND r.coordinate = fr.coordinate
                        AND r.directive_name = 'routine' AND r.source_name = fr.source_name
                        AND (r.source_line < fr.source_line
                             OR (r.source_line = fr.source_line
                                 AND r.source_column < fr.source_column))))
)
-- More than one routine on one root field: a write writes more than once, and a read calls a second
-- routine on the first one's result. The row sits at the head, the individual applications being
-- legal each on their own and the plurality being what has no emitter.
SELECT h.graph_name, h.source_name, h.source_line, h.source_column,
       'MULTIPLE_ROUTINE_NODES' AS code, NULL AS detail, 'anchor' AS stage
  FROM head h
 WHERE h.graph_name = ?1 AND (1 < (SELECT COUNT(*) FROM graphql_directive_application r2
               JOIN graphitron_ast_routine_entry re2
                 ON re2.graph_name = r2.graph_name AND re2.source_name = r2.source_name
                AND re2.source_line = r2.source_line AND re2.source_column = r2.source_column
             WHERE r2.graph_name = h.graph_name AND r2.coordinate = h.coordinate
               AND r2.directive_name = 'routine'))
UNION ALL
-- A read surface written on a write. Three sites state one, and each row sits at its own.
-- On the field or on one of its arguments, each at its own application.
SELECT dc.graph_name, dc.source_name, dc.source_line, dc.source_column,
       'READ_SURFACE_ON_WRITE' AS code, 'condition' AS detail, 'anchor' AS stage
  FROM graphql_directive_application dc
  JOIN graphql_field_element ef
    ON ef.graph_name = dc.graph_name AND ef.coordinate = dc.coordinate
  JOIN head h
    ON h.graph_name = ef.graph_name AND h.type_name = ef.type_name AND h.field_name = ef.field_name
   AND h.operation = 'MUTATION'
 WHERE dc.graph_name = ?1 AND (dc.directive_name = 'condition' AND dc.source_name IS NOT NULL)
UNION ALL
SELECT dc.graph_name, dc.source_name, dc.source_line, dc.source_column,
       'READ_SURFACE_ON_WRITE' AS code, 'condition' AS detail, 'anchor' AS stage
  FROM graphql_directive_application dc
  JOIN graphql_argument_element ef
    ON ef.graph_name = dc.graph_name AND ef.coordinate = dc.coordinate
  JOIN head h
    ON h.graph_name = ef.graph_name AND h.type_name = ef.type_name AND h.field_name = ef.field_name
   AND h.operation = 'MUTATION'
 WHERE dc.graph_name = ?1 AND (dc.directive_name = 'condition' AND dc.source_name IS NOT NULL)
UNION ALL
-- An @orderBy on an argument of a write, at the @orderBy: a routine write, headed by @routine, or a
-- DML write, a mutation field carrying @mutation. The order model covers reads, and a write answers in
-- the order it hands its rows back in.
SELECT ob.graph_name, ob.source_name, ob.source_line, ob.source_column,
       'READ_SURFACE_ON_WRITE' AS code, 'orderBy' AS detail, 'anchor' AS stage
  FROM graphql_directive_application ob
  JOIN graphql_argument_element ae
    ON ae.graph_name = ob.graph_name AND ae.coordinate = ob.coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = ae.graph_name AND ro.type_name = ae.type_name AND ro.operation = 'MUTATION'
 WHERE ob.graph_name = ?1 AND (ob.directive_name = 'orderBy' AND ob.ordinal = 0
   AND (EXISTS (SELECT 1 FROM head h
                 WHERE h.graph_name = ae.graph_name AND h.type_name = ae.type_name
                   AND h.field_name = ae.field_name AND h.operation = 'MUTATION')
        OR EXISTS (SELECT 1 FROM graphql_directive_application mu
                     JOIN graphitron_ast_mutation_entry me
                       ON me.graph_name = mu.graph_name AND me.source_name = mu.source_name
                      AND me.source_line = mu.source_line AND me.source_column = mu.source_column
                    WHERE mu.graph_name = ae.graph_name
                      AND mu.coordinate = ae.type_name || '.' || ae.field_name
                      AND mu.directive_name = 'mutation')))
UNION ALL
-- A root field's path with nothing to depart from, at the @reference that starts it.
SELECT rr.graph_name, rr.source_name, rr.source_line, rr.source_column,
       'ROOT_REFERENCE_WITHOUT_ROUTINE' AS code, CAST(NULL AS VARCHAR) AS detail, 'anchor' AS stage
  FROM root_reference rr
 WHERE rr.graph_name = ?1
UNION ALL
-- A @pivot on a root field, of any operation, at the @pivot: a pivot folds an aggregate of the rows
-- its path reaches into its parent's row, and a root field has no parent row to fold it into. The
-- detail is the field.
SELECT pv.graph_name, pv.source_name, pv.source_line, pv.source_column,
       'PIVOT_AT_ROOT' AS code, pv.coordinate AS detail, 'anchor' AS stage
  FROM graphql_directive_application pv
  JOIN graphql_field_element fe
    ON fe.graph_name = pv.graph_name AND fe.coordinate = pv.coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = fe.graph_name AND ro.type_name = fe.type_name
 WHERE pv.graph_name = ?1 AND (pv.directive_name = 'pivot' AND pv.source_name IS NOT NULL)
UNION ALL
-- A field on the subscription root, at the field's own declaration. Meaningful under the
-- specification and under the directives alike: graphitron generates no subscription resolver
-- yet, so an author works around it rather than fixing it. Keyed on the root operation and not on
-- a type's name, a schema block binding the subscription root under another name being the same
-- schema.
SELECT f.graph_name, f.source_name, f.source_line, f.source_column,
       'SUBSCRIPTION_FIELD' AS code, CAST(NULL AS VARCHAR) AS detail, 'anchor' AS stage
  FROM graphql_ast_field_definition_entry f
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name
   AND ro.operation = 'SUBSCRIPTION'
 WHERE f.graph_name = ?1
UNION ALL
-- An upsert, at its @mutation: meaningful under the directives, and graphitron generates no upsert
-- yet, so an author works around it rather than fixing it. Its claim still conflicts with a @service.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column,
       'MUTATION_UPSERT' AS code, CAST(NULL AS VARCHAR) AS detail, 'anchor' AS stage
  FROM graphitron_ast_mutation_entry m
 WHERE m.graph_name = ?1 AND (m.operation = 'UPSERT')
