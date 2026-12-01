-- What each field's written directives claim it runs, an application at a time, the first written
-- of two one claimer makes of one kind kept: an application none of its directive at its coordinate
-- was written before, an authored one before a minted one.
-- What each field's written directives claim it runs, an application at a time, the first written
-- of two one claimer makes of one kind kept: an application none of its directive at its coordinate
-- was written before, an authored one before a minted one.
WITH claimed (graph_name, coordinate, kind, claimer, source_name, source_line, source_column) AS (
-- @service, wherever it is written.
SELECT f.graph_name, f.coordinate, 'SERVICE', f.coordinate, da.source_name, da.source_line,
       da.source_column
  FROM graphitron_field f
  JOIN graphitron_directive_application da
    ON da.graph_name = f.graph_name AND da.coordinate = f.coordinate
   AND da.directive_name = 'service'
 WHERE f.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_directive_application e
                    WHERE e.graph_name = da.graph_name AND e.coordinate = da.coordinate
                      AND e.directive_name = da.directive_name
                      AND ((e.source_name IS NOT NULL AND da.source_name IS NULL)
                        OR (e.source_name, e.source_line, e.source_column)
                           < (da.source_name, da.source_line, da.source_column)
                        OR (e.source_name IS NULL AND da.source_name IS NULL AND e.ordinal < da.ordinal))))
UNION ALL
-- @routine on a query or mutation root field. Below a root a routine is a step of the field's path,
-- never a producer of its own, split or not (Alf, 2026-11-25): inline it is a lateral in the parent's
-- statement, and split, or as a child connection, the producer is the split's SELECT and the routine
-- the path's first step.
SELECT f.graph_name, f.coordinate, 'ROUTINE', f.coordinate, da.source_name, da.source_line,
       da.source_column
  FROM graphitron_field f
  JOIN graphitron_directive_application da
    ON da.graph_name = f.graph_name AND da.coordinate = f.coordinate
   AND da.directive_name = 'routine'
 WHERE f.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphql_root_operation ro
                WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                  AND ro.operation IN ('QUERY', 'MUTATION'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application e
                    WHERE e.graph_name = da.graph_name AND e.coordinate = da.coordinate
                      AND e.directive_name = da.directive_name
                      AND ((e.source_name IS NOT NULL AND da.source_name IS NULL)
                        OR (e.source_name, e.source_line, e.source_column)
                           < (da.source_name, da.source_line, da.source_column)
                        OR (e.source_name IS NULL AND da.source_name IS NULL AND e.ordinal < da.ordinal))))
UNION ALL
-- @mutation on a mutation-root field, by the verb written: graphitron generates the write, so it
-- conflicts with a @service, whose author provides the code, whichever verb is written. A verb the
-- decode could not read is a WRITE, the generated write all the same.
SELECT f.graph_name, f.coordinate,
       CASE WHEN m.operation IN ('INSERT', 'UPDATE', 'DELETE', 'UPSERT') THEN m.operation
            ELSE 'WRITE' END,
       f.coordinate, da.source_name, da.source_line, da.source_column
  FROM graphitron_field f
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_directive_application da
    ON da.graph_name = f.graph_name AND da.coordinate = f.coordinate
   AND da.directive_name = 'mutation'
  LEFT JOIN graphitron_ast_mutation_entry m
    ON m.graph_name = da.graph_name AND m.source_name = da.source_name
   AND m.source_line = da.source_line AND m.source_column = da.source_column
 WHERE f.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_directive_application e
                    WHERE e.graph_name = da.graph_name AND e.coordinate = da.coordinate
                      AND e.directive_name = da.directive_name
                      AND ((e.source_name IS NOT NULL AND da.source_name IS NULL)
                        OR (e.source_name, e.source_line, e.source_column)
                           < (da.source_name, da.source_line, da.source_column)
                        OR (e.source_name IS NULL AND da.source_name IS NULL AND e.ordinal < da.ordinal))))
UNION ALL
-- @lookupKey on an argument, at the query root or on a split child, where the argument's
-- application was written; inline below a root, the keys narrow the parent's statement and the
-- field reads.
SELECT f.graph_name, f.coordinate, 'LOOKUP', a.coordinate, da.source_name, da.source_line,
       da.source_column
  FROM graphitron_field f
  JOIN graphitron_argument a
    ON a.graph_name = f.graph_name AND a.type_name = f.type_name AND a.field_name = f.field_name
  JOIN graphitron_directive_application da
    ON da.graph_name = a.graph_name AND da.coordinate = a.coordinate
   AND da.directive_name = 'lookupKey'
 WHERE f.graph_name = ?1 AND ((EXISTS (SELECT 1 FROM graphql_root_operation ro
                WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                  AND ro.operation = 'QUERY')
    OR EXISTS (SELECT 1 FROM graphitron_directive_application s
                WHERE s.graph_name = f.graph_name AND s.coordinate = f.coordinate
                  AND s.directive_name = 'splitQuery'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application e
                    WHERE e.graph_name = da.graph_name AND e.coordinate = da.coordinate
                      AND e.directive_name = da.directive_name
                      AND ((e.source_name IS NOT NULL AND da.source_name IS NULL)
                        OR (e.source_name, e.source_line, e.source_column)
                           < (da.source_name, da.source_line, da.source_column)
                        OR (e.source_name IS NULL AND da.source_name IS NULL AND e.ordinal < da.ordinal))))
)
SELECT graph_name,
       coordinate,
       kind,
       claimer,
       CAST(0 AS INTEGER) AS priority,
       'producer-claims' AS stage,
       source_name,
       source_line,
       source_column,
       graph_name AS element_graph_ref,
       coordinate AS element_coordinate_ref, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM claimed
 WHERE claimed.graph_name = ?1
