-- A @condition is a call per table its occurrence binds: the table an argument's column, a node id's
-- key or a field's rows sit in, so the overload whose table parameter takes the table the call is
-- applied to, as graphitron_occurrence_applied_table states it, is the one called, and one
-- declaration per participant of a multitable field keeps its own typed columns. A field whose
-- participants a discriminator tells apart binds the table they share and, at a root, each
-- participant's own table, and its own @condition is a call on the shared table alone.
-- The overloads taking the table by its own class where any does, else those taking any table. An
-- overload is offered for each table an occurrence binds where it is one of the overloads the
-- reference a @condition's condition: writes names, as graphitron_code_reference_overload states
-- them, and a condition method with a table parameter taking the bound table, and it takes it
-- exactly where it takes it by the table's own class rather than as any table. The argument the
-- reference is written under is its owner, completing its key in graphitron_code_reference.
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
               n.coordinate AS application_coordinate, n.ordinal AS application_ordinal,
               n.owner AS application_owner,
               MAX(CASE WHEN pt.fit = 'CLASS' THEN 1 ELSE 0 END) AS exact
          FROM graphitron_occurrence_applied_table b
          JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
          JOIN graphitron_code_reference_overload n
            ON n.graph_name = ?1 AND n.graph_name = o.graph_name AND n.coordinate = o.element_coordinate
           AND n.directive_name = 'condition' AND n.owner = 'condition'
          JOIN code_condition_method cm
            ON cm.source_name = n.source_name AND cm.class_name = n.class_name
           AND cm.method_name = n.method_name AND cm.descriptor = n.descriptor
          JOIN graphitron_call_parameter_table pt
            ON pt.graph_name = ?1 AND pt.fit <> 'RECORD'
           AND pt.source_name = cm.source_name AND pt.class_name = cm.class_name
           AND pt.method_name = cm.method_name AND pt.descriptor = cm.descriptor
           AND pt.table_source_name = b.applied_source_name AND pt.table_schema = b.applied_schema
           AND pt.table_name = b.applied_table
         WHERE b.graph_name = ?1
           -- A field whose participants a discriminator tells apart reads its rows off the table they
           -- share, so its own @condition is applied there alone, not on a participant's own table.
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                            WHERE x.graph_name = b.graph_name AND x.coordinate = b.coordinate
                              AND x.recognized_by = 'DISCRIMINATOR'
                              AND (x.base_source_name, x.base_schema, x.base_name)
                                  IS DISTINCT FROM (b.applied_source_name, b.applied_schema, b.applied_table))
         GROUP BY b.graph_name, b.coordinate, b.bound, cm.source_name, cm.class_name, cm.method_name,
                  cm.descriptor, n.coordinate, n.ordinal, n.owner) f
 WHERE f.graph_name = ?1 AND (NOT EXISTS (
         SELECT 1
           FROM (SELECT b.graph_name, b.coordinate, b.bound, cm.source_name AS method_source_name,
                     cm.class_name AS method_class_name, cm.method_name, cm.descriptor AS method_descriptor,
                     n.coordinate AS application_coordinate, n.ordinal AS application_ordinal,
                     MAX(CASE WHEN pt.fit = 'CLASS' THEN 1 ELSE 0 END) AS exact
                FROM graphitron_occurrence_applied_table b
                JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
                JOIN graphitron_code_reference_overload n
                  ON n.graph_name = ?1 AND n.graph_name = o.graph_name AND n.coordinate = o.element_coordinate
                 AND n.directive_name = 'condition' AND n.owner = 'condition'
                JOIN code_condition_method cm
                  ON cm.source_name = n.source_name AND cm.class_name = n.class_name
                 AND cm.method_name = n.method_name AND cm.descriptor = n.descriptor
                JOIN graphitron_call_parameter_table pt
                  ON pt.graph_name = ?1 AND pt.fit <> 'RECORD'
                 AND pt.source_name = cm.source_name AND pt.class_name = cm.class_name
                 AND pt.method_name = cm.method_name AND pt.descriptor = cm.descriptor
                 AND pt.table_source_name = b.applied_source_name AND pt.table_schema = b.applied_schema
                 AND pt.table_name = b.applied_table
               WHERE b.graph_name = ?1
               GROUP BY b.graph_name, b.coordinate, b.bound, cm.source_name, cm.class_name, cm.method_name,
                        cm.descriptor, n.coordinate, n.ordinal) g
          WHERE g.graph_name = f.graph_name AND g.coordinate = f.coordinate
            AND g.bound = f.bound AND g.exact > f.exact))
