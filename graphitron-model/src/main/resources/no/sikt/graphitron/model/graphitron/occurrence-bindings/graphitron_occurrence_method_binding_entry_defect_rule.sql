-- An @externalField whose reference resolved to a method it may name, bound at a table its values are
-- rows of that the method does not accept: its parameter is typed on another table's class or record,
-- so the binding has no expression, no call having been pinned there.
-- Reported once per reference, at the reference, the first table the parameter does not accept in
-- the detail.
SELECT r.graph_name,
       r.source_name,
       r.source_line,
       r.source_column,
       'PARAMETER_MISMATCH' AS code,
       MIN(b.bound) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_binding b
  JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
  JOIN graphitron_code_reference r
    ON r.graph_name = o.graph_name AND r.coordinate = o.element_coordinate
   AND r.directive_name = 'externalField' AND r.kind = 'ROOT'
  JOIN code_external_field_method m
    ON m.source_name = r.method_source_name AND m.class_name = r.method_class_name
   AND m.method_name = r.method_name AND m.descriptor = r.method_descriptor
 WHERE r.graph_name = ?1 AND (b.kind = 'EXPRESSION'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_expression e
                    WHERE e.graph_name = b.graph_name AND e.coordinate = b.coordinate AND e.bound = b.bound))
 GROUP BY r.graph_name, r.source_name, r.source_line, r.source_column
UNION ALL
-- An @externalField whose field also writes a @reference path: the expression would bind at the
-- path's landing, which the binding does not state yet, so it is deferred rather than bound at the
-- source table the path leaves. Reported at the @reference, the directive to remove.
SELECT ref.graph_name,
       ref.source_name,
       ref.source_line,
       ref.source_column,
       'EXTERNAL_FIELD_PATH_UNSUPPORTED' AS code,
       x.coordinate AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_binding_claim x
  JOIN graphitron_directive_application ref
    ON ref.graph_name = x.graph_name AND ref.coordinate = x.coordinate
   AND ref.directive_name = 'reference'
 WHERE ref.graph_name = ?1 AND (x.kind = 'EXPRESSION' AND ref.source_line IS NOT NULL)
UNION ALL
-- A @condition's parameter nothing binds, at the reference the @condition names its method by: once
-- per written directive, the detail the first such parameter.
SELECT d.graph_name,
       COALESCE(r.source_name, da.source_name) AS source_name,
       COALESCE(r.source_line, da.source_line) AS source_line,
       COALESCE(r.source_column, da.source_column) AS source_column,
       d.code,
       CASE WHEN d.code = 'PARAMETER_NAMES_MISSING' THEN MIN(cm.method_class_name) ELSE MIN(d.parameter_name) END AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call_parameter_defect d
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = d.graph_name AND oc.coordinate = d.coordinate AND oc.call = d.call
  LEFT JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = d.graph_name AND cm.coordinate = d.coordinate AND cm.call = d.call
  JOIN graphitron_directive_application da
    ON da.graph_name = oc.graph_name AND da.coordinate = oc.application_coordinate
   AND da.directive_name = oc.application_directive AND da.ordinal = oc.application_ordinal
  LEFT JOIN graphitron_code_reference r
    ON r.graph_name = oc.graph_name AND r.coordinate = oc.application_coordinate
   AND r.directive_name = oc.application_directive AND r.ordinal = oc.application_ordinal
   AND r.owner = oc.application_directive AND r.method_descriptor IS NOT NULL
 WHERE d.graph_name = ?1 AND (d.call_kind IN ('CONDITION') AND COALESCE(r.source_name, da.source_name) IS NOT NULL)
 GROUP BY d.graph_name, COALESCE(r.source_name, da.source_name), COALESCE(r.source_line, da.source_line),
          COALESCE(r.source_column, da.source_column), d.code
