-- The defects the directive-applications stage raises, off the authored applications it has just
-- resolved across the expanded schema.
-- A @mutation with no verb, at the @mutation as written: the verb is the write graphitron
-- generates, so without one there is none. Its claim, WRITE, still conflicts with a @service.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'MUTATION_WITHOUT_VERB' AS code, CAST(NULL AS VARCHAR) AS detail, 'directive-applications' AS stage
  FROM graphitron_directive_application_authored da
 WHERE da.graph_name = ?1 AND (da.directive_name = 'mutation'
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_mutation_entry m
                    WHERE m.graph_name = da.graph_name AND m.source_name = da.source_name
                      AND m.source_line = da.source_line AND m.source_column = da.source_column))
UNION ALL
-- A @mutation on a field of any type but the one the schema binds as its mutation root, at the
-- @mutation as written: a write runs as a top-level mutation field, so anywhere else the directive
-- names a write nothing would run, and reading it as no claim would ignore what the author wrote.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'MUTATION_MISPLACED' AS code, da.coordinate AS detail, 'directive-applications' AS stage
  FROM graphitron_directive_application_authored da
  -- The application's parent entry is the field definition it was written on.
  JOIN graphql_ast_entry e
    ON e.graph_name = da.graph_name AND e.source_name = da.source_name
   AND e.source_line = da.source_line AND e.source_column = da.source_column
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = e.graph_name AND d.source_name = e.source_name
   AND d.source_line = e.parent_line AND d.source_column = e.parent_column
 WHERE da.graph_name = ?1 AND (da.directive_name = 'mutation'
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = d.graph_name AND ro.operation = 'MUTATION'
                      AND ro.type_name = d.type_name))
UNION ALL
-- The code references naming no method to call are CODE_REFERENCE_INCOMPLETE, each at the
-- reference's directive as written, the detail the kind of reference: condition, service or
-- externalField.
-- A @condition with no method to call: no condition: argument, or one naming no className or no
-- method. The predicate is the method's, and @condition defaults neither name, so there is none. Read
-- off the references code-references wrote, which hold a row only where a class is named and a
-- method name only where one is written.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'CODE_REFERENCE_INCOMPLETE' AS code, 'condition' AS detail, 'directive-applications' AS stage
  FROM graphitron_directive_application_authored da
 WHERE da.graph_name = ?1 AND (da.directive_name = 'condition'
   AND NOT EXISTS (SELECT 1 FROM graphitron_code_reference cr
                    WHERE cr.graph_name = da.graph_name AND cr.coordinate = da.coordinate
                      AND cr.directive_name = da.directive_name AND cr.ordinal = da.ordinal
                      AND cr.named_method IS NOT NULL))
UNION ALL
-- A condition a path element writes that names no method to call, at the condition as written: one
-- naming no className writes no code reference, and one naming no method a reference with none. The
-- condition is the method's, and a path element defaults neither name, so there is none; the rule,
-- and the detail, are a @condition's. Read off what was written: the object value
-- at an element's condition field, and the reference the decode wrote at the same position. Every
-- path element, a sort key's included, so a reader asking for a condition method under an element
-- misses no condition an author wrote.
SELECT v.graph_name, v.source_name, v.source_line, v.source_column, 'CODE_REFERENCE_INCOMPLETE' AS code,
       'condition' AS detail, 'directive-applications' AS stage
  FROM graphql_ast_value_entry v
  JOIN graphitron_ast_reference_element_entry e
    ON e.graph_name = v.graph_name AND e.source_name = v.source_name
   AND e.source_line = v.parent_line AND e.source_column = v.parent_column
 WHERE v.graph_name = ?1 AND (v.object_field_name = 'condition' AND v.kind = 'OBJECT'
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_code_reference_entry c
                    WHERE c.graph_name = v.graph_name AND c.source_name = v.source_name
                      AND c.source_line = v.source_line AND c.source_column = v.source_column
                      AND c.method IS NOT NULL))
UNION ALL
-- An @externalField naming no class, at the @externalField as written: its method defaults to the
-- field's name, but nothing defaults the class, so there is no method to call. A reference naming no
-- class writes no code reference, as for @condition.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'CODE_REFERENCE_INCOMPLETE' AS code, 'externalField' AS detail, 'directive-applications' AS stage
  FROM graphitron_directive_application_authored da
 WHERE da.graph_name = ?1 AND (da.directive_name = 'externalField'
   AND NOT EXISTS (SELECT 1 FROM graphitron_code_reference cr
                    WHERE cr.graph_name = da.graph_name AND cr.coordinate = da.coordinate
                      AND cr.directive_name = da.directive_name AND cr.ordinal = da.ordinal))
UNION ALL
-- A @service with no method to call, at the @service as written: a service: naming no className or
-- no method. The field's value is the method's, and @service defaults neither name, so there is none;
-- a service: left out altogether is the schema's to refuse, the argument being required. Read off
-- the references code-references wrote, as for @condition.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'CODE_REFERENCE_INCOMPLETE' AS code, 'service' AS detail, 'directive-applications' AS stage
  FROM graphitron_directive_application_authored da
 WHERE da.graph_name = ?1 AND (da.directive_name = 'service'
   AND NOT EXISTS (SELECT 1 FROM graphitron_code_reference cr
                    WHERE cr.graph_name = da.graph_name AND cr.coordinate = da.coordinate
                      AND cr.directive_name = da.directive_name AND cr.ordinal = da.ordinal
                      AND cr.named_method IS NOT NULL))
