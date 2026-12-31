-- Getter defect rule: the rows the occurrence-bindings stage writes into graphitron_entry_defect for
-- the getter a field with arguments read off the object its parent holds is read by, once taken;
-- graphitron_occurrence_getter_member_entry_defect_rule judges the fields no getter is taken for. No
-- directive writes a getter, so each is reported at the field's @field where one is written, since
-- that is the name to fix, and at the field otherwise; a declaration reached at several occurrences
-- is one site, reported once.
-- A getter call's parameter that takes the request's environment, that no argument names, that the
-- argument naming it does not fit, or that has no name: once per field and code, the detail the first
-- such parameter, or where none carries a name, the class compiled without them.
SELECT d.graph_name,
       COALESCE(da.source_name, gf.source_name) AS source_name,
       COALESCE(da.source_line, gf.source_line) AS source_line,
       COALESCE(da.source_column, gf.source_column) AS source_column,
       d.code,
       CASE WHEN d.code = 'PARAMETER_NAMES_MISSING' THEN MIN(cm.method_class_name) ELSE MIN(d.parameter_name) END AS detail,
       'occurrence-bindings' AS stage
  FROM graphitron_occurrence_call_parameter_defect d
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = d.graph_name AND cm.coordinate = d.coordinate AND cm.call = d.call
  JOIN graphitron_occurrence o ON o.graph_name = d.graph_name AND o.coordinate = d.coordinate
  JOIN graphql_field_element fe ON fe.graph_name = o.graph_name AND fe.coordinate = o.element_coordinate
  JOIN graphql_field gf
    ON gf.graph_name = fe.graph_name AND gf.type_name = fe.type_name AND gf.field_name = fe.field_name
  LEFT JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate AND da.directive_name = 'field'
 WHERE d.graph_name = ?1 AND d.call_kind = 'GETTER' AND COALESCE(da.source_line, gf.source_line) IS NOT NULL
 GROUP BY d.graph_name, COALESCE(da.source_name, gf.source_name), COALESCE(da.source_line, gf.source_line),
          COALESCE(da.source_column, gf.source_column), d.code
UNION ALL
-- An argument of a field read by a getter that none of the getter's parameters takes: the getter
-- is called with the arguments its parameters name, so the value a client sends for this one goes
-- nowhere. A getter taking the request's environment, or one whose class carries no parameter names,
-- is that parameter's defect and nothing more.
-- Reported at the argument.
SELECT DISTINCT a.graph_name, el.source_name, el.source_line, el.source_column,
       'ARGUMENT_UNBOUND', CAST(NULL AS VARCHAR), 'occurrence-bindings'
  FROM graphitron_occurrence_call c
  JOIN graphitron_occurrence a
    ON a.graph_name = c.graph_name AND a.parent_coordinate = c.coordinate AND a.kind = 'FIELD_ARGUMENT'
  JOIN graphql_ast_element_entry el
    ON el.graph_name = a.graph_name AND el.coordinate = a.element_coordinate
 WHERE c.graph_name = ?1 AND c.call_kind = 'GETTER'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_parameter b
                    WHERE b.graph_name = a.graph_name AND b.coordinate = a.coordinate
                      AND b.call_coordinate = c.coordinate AND b.call = c.call)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter_defect d
                    WHERE d.graph_name = c.graph_name AND d.coordinate = c.coordinate AND d.call = c.call
                      AND d.code IN ('DATA_FETCHING_ENVIRONMENT_PARAMETER', 'PARAMETER_NAMES_MISSING'))
