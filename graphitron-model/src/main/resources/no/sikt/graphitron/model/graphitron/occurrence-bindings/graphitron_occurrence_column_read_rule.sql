-- Occurrence column read rule: what each field answers the column it reads as, off the column bindings
-- and pivot slots the stage has just written. A generated enum's constant is its database literal where
-- the field's scalar answers that class so; a text column under a GraphQL enum answers the enum's own
-- names alone; anything else, a list of either included, is the value read.
SELECT oc.graph_name, oc.coordinate, oc.bound, oc.kind,
       CASE WHEN f.is_list THEN 'VALUE'
            WHEN EXISTS (SELECT 1 FROM graphitron_scalar_enum_literal l
                          WHERE l.graph_name = f.graph_name AND l.type_name = f.named_type
                            AND l.source_name = c.source_name AND l.class_fqn = c.binding_type)
              THEN 'DATABASE_LITERAL'
            WHEN t.kind = 'ENUM' AND c.binding_type = 'java.lang.String' THEN 'KNOWN_NAME'
            ELSE 'VALUE' END AS answers
  FROM graphitron_occurrence_column oc
  JOIN graphitron_occurrence o ON o.graph_name = oc.graph_name AND o.coordinate = oc.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
  JOIN sql_column c
    ON c.source_name = oc.table_source_name AND c.table_schema = oc.table_schema
   AND c.table_name = oc.table_name AND c.column_name = oc.column_name
 WHERE oc.graph_name = ?1 AND o.kind = 'FIELD'
UNION ALL
-- A slot is a single scalar, so its enum is no GraphQL one.
SELECT s.graph_name, s.coordinate, s.bound, s.kind,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_scalar_enum_literal l
                          WHERE l.graph_name = f.graph_name AND l.type_name = f.named_type
                            AND l.source_name = c.source_name AND l.class_fqn = c.binding_type)
              THEN 'DATABASE_LITERAL'
            ELSE 'VALUE' END
  FROM graphitron_occurrence_pivot_slot s
  JOIN graphitron_occurrence_pivot p ON p.graph_name = s.graph_name AND p.coordinate = s.pivot_coordinate
  JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN sql_column c
    ON c.source_name = p.table_source_name AND c.table_schema = p.table_schema
   AND c.table_name = p.table_name AND c.column_name = p.value_column_name
 WHERE s.graph_name = ?1
