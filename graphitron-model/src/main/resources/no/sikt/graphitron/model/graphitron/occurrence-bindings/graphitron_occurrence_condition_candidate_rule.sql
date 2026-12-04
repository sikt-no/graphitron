-- A @condition is a call per table its occurrence binds: the table an argument's column, a node id's
-- key or a field's rows sit in, so the overload whose table parameter takes that table is the one
-- called, and one declaration per participant of a multitable field keeps its own typed columns.
WITH bound_table (graph_name, coordinate, bound, source_name, schema_name, table_name) AS (
  -- Each table an occurrence binds, whichever binding names it.
  SELECT graph_name, coordinate, bound, table_source_name, table_schema, table_name
    FROM graphitron_occurrence_binding_table
  UNION
  SELECT graph_name, coordinate, bound, table_source_name, table_schema, table_name
    FROM graphitron_occurrence_column
  UNION
  -- A node id's call is applied to the node's table where a join path from the rows it is read
  -- under lands there, and otherwise to those rows' own table, the id's key handed to it: the
  -- table its overload takes is that one.
  SELECT n.graph_name, n.coordinate, n.bound, COALESCE(r.table_source_name, n.table_source_name),
         COALESCE(r.table_schema, n.table_schema), COALESCE(r.table_name, n.table_name)
    FROM graphitron_occurrence_node_id n
    LEFT JOIN graphitron_occurrence_row_input r
      ON r.graph_name = n.graph_name AND r.coordinate = n.coordinate
     AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table pn
                       JOIN graphitron_join_path jp
                         ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
                        AND jp.target_type = pn.target_type
                      WHERE pn.graph_name = n.graph_name AND pn.coordinate = n.coordinate
                        AND pn.start_source_name = r.table_source_name AND pn.start_schema = r.table_schema
                        AND pn.start_table = r.table_name
                        AND jp.target_source_name = n.table_source_name AND jp.target_schema = n.table_schema
                        AND jp.target_table = n.table_name)
)
-- The overloads taking the table by its own class where any does, else those taking any table. An
-- overload is offered for each table an occurrence binds where the class and method a @condition's
-- condition: names, by the application it is written in, has a table parameter taking the bound
-- table, and it takes it exactly where it takes it by the table's own class rather than as any table.
SELECT f.graph_name,
       f.coordinate,
       'condition:' || f.bound AS call,
       'CONDITION' AS call_kind,
       f.method_source_name,
       f.method_class_name,
       f.method_name,
       f.method_descriptor,
       f.application_coordinate,
       'condition' AS application_directive,
       f.application_ordinal
  FROM (SELECT b.graph_name, b.coordinate, b.bound, cm.source_name AS method_source_name,
               cm.class_name AS method_class_name, cm.method_name, cm.descriptor AS method_descriptor,
               app.coordinate AS application_coordinate, app.ordinal AS application_ordinal,
               MAX(CASE WHEN pt.fit = 'CLASS' THEN 1 ELSE 0 END) AS exact
          FROM bound_table b
          JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
          JOIN graphql_directive_application app
            ON app.graph_name = o.graph_name AND app.coordinate = o.element_coordinate
           AND app.directive_name = 'condition'
          JOIN graphql_ast_entry arg
            ON arg.graph_name = app.graph_name AND arg.source_name = app.source_name
           AND arg.parent_line = app.source_line AND arg.parent_column = app.source_column
          JOIN graphql_ast_value_entry v
            ON v.graph_name = arg.graph_name AND v.source_name = arg.source_name
           AND v.holder_line = arg.source_line AND v.holder_column = arg.source_column
          JOIN graphitron_ast_code_reference_entry r
            ON r.graph_name = v.graph_name AND r.source_name = v.source_name
           AND r.source_line = v.source_line AND r.source_column = v.source_column
           AND r.argument_name = 'condition' AND r.argument_index IS NULL
          JOIN code_graph_class m ON m.graph_name = o.graph_name AND m.class_name = r.class_name
          JOIN code_condition_method cm
            ON cm.source_name = m.source_name AND cm.class_name = m.class_name AND cm.method_name = r.method
          JOIN graphitron_call_parameter_table pt
            ON pt.graph_name = ?1 AND pt.fit <> 'RECORD'
           AND pt.source_name = cm.source_name AND pt.class_name = cm.class_name
           AND pt.method_name = cm.method_name AND pt.descriptor = cm.descriptor
           AND pt.table_source_name = b.source_name AND pt.table_schema = b.schema_name
           AND pt.table_name = b.table_name
         GROUP BY b.graph_name, b.coordinate, b.bound, cm.source_name, cm.class_name, cm.method_name,
                  cm.descriptor, app.coordinate, app.ordinal) f
 WHERE f.graph_name = ?1 AND (NOT EXISTS (
         SELECT 1
           FROM (SELECT b.graph_name, b.coordinate, b.bound, cm.source_name AS method_source_name,
                     cm.class_name AS method_class_name, cm.method_name, cm.descriptor AS method_descriptor,
                     app.coordinate AS application_coordinate, app.ordinal AS application_ordinal,
                     MAX(CASE WHEN pt.fit = 'CLASS' THEN 1 ELSE 0 END) AS exact
                FROM bound_table b
                JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
                JOIN graphql_directive_application app
                  ON app.graph_name = o.graph_name AND app.coordinate = o.element_coordinate
                 AND app.directive_name = 'condition'
                JOIN graphql_ast_entry arg
                  ON arg.graph_name = app.graph_name AND arg.source_name = app.source_name
                 AND arg.parent_line = app.source_line AND arg.parent_column = app.source_column
                JOIN graphql_ast_value_entry v
                  ON v.graph_name = arg.graph_name AND v.source_name = arg.source_name
                 AND v.holder_line = arg.source_line AND v.holder_column = arg.source_column
                JOIN graphitron_ast_code_reference_entry r
                  ON r.graph_name = v.graph_name AND r.source_name = v.source_name
                 AND r.source_line = v.source_line AND r.source_column = v.source_column
                 AND r.argument_name = 'condition' AND r.argument_index IS NULL
                JOIN code_graph_class m ON m.graph_name = o.graph_name AND m.class_name = r.class_name
                JOIN code_condition_method cm
                  ON cm.source_name = m.source_name AND cm.class_name = m.class_name AND cm.method_name = r.method
                JOIN graphitron_call_parameter_table pt
                  ON pt.graph_name = ?1 AND pt.fit <> 'RECORD'
                 AND pt.source_name = cm.source_name AND pt.class_name = cm.class_name
                 AND pt.method_name = cm.method_name AND pt.descriptor = cm.descriptor
                 AND pt.table_source_name = b.source_name AND pt.table_schema = b.schema_name
                 AND pt.table_name = b.table_name
               GROUP BY b.graph_name, b.coordinate, b.bound, cm.source_name, cm.class_name, cm.method_name,
                        cm.descriptor, app.coordinate, app.ordinal) g
          WHERE g.graph_name = f.graph_name AND g.coordinate = f.coordinate
            AND g.bound = f.bound AND g.exact > f.exact))
