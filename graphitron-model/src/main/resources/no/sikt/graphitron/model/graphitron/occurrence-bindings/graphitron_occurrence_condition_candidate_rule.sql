-- A @condition is a call per table its occurrence binds: the table an argument's column, a node id's
-- key or a field's rows sit in, so the overload whose table parameter takes the table the call is
-- applied to, as graphitron_occurrence_applied_table states it, is the one called, and one
-- declaration per participant of a multitable field keeps its own typed columns.
-- The overloads taking the table by its own class where any does, else those taking any table. An
-- overload is offered for each table an occurrence binds where the class and method a @condition's
-- condition: names, by the application it is written in, has a table parameter taking the bound
-- table, and it takes it exactly where it takes it by the table's own class rather than as any table.
-- The argument the reference is written under is its owner, completing its key in
-- graphitron_code_reference, which a written reference at the application's root is spelled as.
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
       f.application_ordinal,
       f.application_owner
  FROM (SELECT b.graph_name, b.coordinate, b.bound, cm.source_name AS method_source_name,
               cm.class_name AS method_class_name, cm.method_name, cm.descriptor AS method_descriptor,
               app.coordinate AS application_coordinate, app.ordinal AS application_ordinal,
               r.argument_name AS application_owner,
               MAX(CASE WHEN pt.fit = 'CLASS' THEN 1 ELSE 0 END) AS exact
          FROM graphitron_occurrence_applied_table b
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
           AND pt.table_source_name = b.applied_source_name AND pt.table_schema = b.applied_schema
           AND pt.table_name = b.applied_table
         WHERE b.graph_name = ?1
         GROUP BY b.graph_name, b.coordinate, b.bound, cm.source_name, cm.class_name, cm.method_name,
                  cm.descriptor, app.coordinate, app.ordinal, r.argument_name) f
 WHERE f.graph_name = ?1 AND (NOT EXISTS (
         SELECT 1
           FROM (SELECT b.graph_name, b.coordinate, b.bound, cm.source_name AS method_source_name,
                     cm.class_name AS method_class_name, cm.method_name, cm.descriptor AS method_descriptor,
                     app.coordinate AS application_coordinate, app.ordinal AS application_ordinal,
                     MAX(CASE WHEN pt.fit = 'CLASS' THEN 1 ELSE 0 END) AS exact
                FROM graphitron_occurrence_applied_table b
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
                 AND pt.table_source_name = b.applied_source_name AND pt.table_schema = b.applied_schema
                 AND pt.table_name = b.applied_table
               WHERE b.graph_name = ?1
               GROUP BY b.graph_name, b.coordinate, b.bound, cm.source_name, cm.class_name, cm.method_name,
                        cm.descriptor, app.coordinate, app.ordinal) g
          WHERE g.graph_name = f.graph_name AND g.coordinate = f.coordinate
            AND g.bound = f.bound AND g.exact > f.exact))
