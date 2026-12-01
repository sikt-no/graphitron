-- What a written directive says wrong of the field it sits on, judged by that field's target before
-- any occurrence reads it, raised by field-targets, the first stage holding the field targets: a
-- @lookupKey on a field returning a connection, which pages where the keys answer one row each, and
-- a @referenceFor on a field with no participants to route.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column,
       'LOOKUP_KEY_ON_CONNECTION' AS code, CAST(NULL AS VARCHAR) AS detail, 'field-targets' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_application da
  JOIN graphitron_argument a ON a.graph_name = da.graph_name AND a.coordinate = da.coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = a.graph_name AND ft.type_name = a.type_name AND ft.field_name = a.field_name
 WHERE da.graph_name = ?1 AND (da.directive_name = 'lookupKey' AND ft.wrapper_type_name IS NOT NULL)
UNION ALL
-- A @referenceFor on an output field, at each application, the detail naming the field. It states one
-- participant's join path from the parent's row, so it means something only on a field below the
-- root whose target, unwrapped from a connection, is a union or an interface with no table of its
-- own, its participants each on a table of its own. A root field has no parent row to depart from,
-- a field returning one type has one table and no participant, and a single-table interface's
-- participants share its table, a column telling them apart. Placement alone: whether the type it
-- names is a participant, and whether its path arrives, are the path rules' to say.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'REFERENCE_FOR_MISPLACED' AS code, da.coordinate AS detail, 'field-targets' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphql_directive_application da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  -- an output field: the type declaring it is an object or an interface
  JOIN graphitron_type dt
    ON dt.graph_name = f.graph_name AND dt.type_name = f.type_name
   AND dt.kind IN ('OBJECT', 'INTERFACE')
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type t ON t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name
 WHERE da.graph_name = ?1 AND (da.directive_name = 'referenceFor'
   AND (EXISTS (SELECT 1 FROM graphql_root_operation ro
                 WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name)
        OR t.kind NOT IN ('UNION', 'INTERFACE')
        OR EXISTS (SELECT 1 FROM graphitron_tabletype tt
                    WHERE tt.graph_name = t.graph_name AND tt.type_name = t.type_name)))
