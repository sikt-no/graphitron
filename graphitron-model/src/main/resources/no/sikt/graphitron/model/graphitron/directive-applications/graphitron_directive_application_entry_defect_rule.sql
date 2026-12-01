-- The defects the directive-applications stage raises, off the applications it has just written
-- across the expanded schema.
-- A @mutation with no verb, at the @mutation as written: the verb is the write graphitron
-- generates, so without one there is none. Its claim, WRITE, still conflicts with a @service.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'MUTATION_WITHOUT_VERB' AS code, CAST(NULL AS VARCHAR) AS detail, 'directive-applications' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_directive_application da
 WHERE da.graph_name = ?1 AND (da.directive_name = 'mutation' AND da.origin = 'AUTHORED'
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_mutation_entry m
                    WHERE m.graph_name = da.graph_name AND m.source_name = da.source_name
                      AND m.source_line = da.source_line AND m.source_column = da.source_column))
UNION ALL
-- A @condition with no method to call, at the @condition as written: no condition: argument, or one
-- naming no className or no method. The predicate is the method's, and @condition defaults neither
-- name, so there is none. Read off the references code-references wrote, which hold a row only where a
-- class is named and a method name only where one is written.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'CONDITION_WITHOUT_METHOD' AS code, CAST(NULL AS VARCHAR) AS detail, 'directive-applications' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_directive_application da
 WHERE da.graph_name = ?1 AND (da.directive_name = 'condition' AND da.origin = 'AUTHORED'
   AND NOT EXISTS (SELECT 1 FROM graphitron_code_reference cr
                    WHERE cr.graph_name = da.graph_name AND cr.coordinate = da.coordinate
                      AND cr.directive_name = da.directive_name AND cr.ordinal = da.ordinal
                      AND cr.named_method IS NOT NULL))
UNION ALL
-- A @service with no method to call, at the @service as written: a service: naming no className or
-- no method. The field's value is the method's, and @service defaults neither name, so there is none;
-- a service: left out altogether is the schema's to refuse, the argument being required. Read off
-- the references code-references wrote, as for @condition.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'SERVICE_WITHOUT_METHOD' AS code, CAST(NULL AS VARCHAR) AS detail, 'directive-applications' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_directive_application da
 WHERE da.graph_name = ?1 AND (da.directive_name = 'service' AND da.origin = 'AUTHORED'
   AND NOT EXISTS (SELECT 1 FROM graphitron_code_reference cr
                    WHERE cr.graph_name = da.graph_name AND cr.coordinate = da.coordinate
                      AND cr.directive_name = da.directive_name AND cr.ordinal = da.ordinal
                      AND cr.named_method IS NOT NULL))
