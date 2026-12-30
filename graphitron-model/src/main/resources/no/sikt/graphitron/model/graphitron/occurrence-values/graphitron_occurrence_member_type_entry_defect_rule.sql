-- Member type defect rule: the rows the occurrence-values stage writes into
-- graphitron_entry_defect, at the field, where the member of the object its parent holds that the
-- field is read by returns what the field cannot hold. The member is the one the field's binding names
-- (graphitron_occurrence_binding_value), so a name the class does not offer, MEMBER_UNRESOLVED's, is
-- not judged here, nor an errors field, which the error channel fills. A member declared as a type
-- variable says nothing of what it returns and is judged by none of these. Once per field, whatever the
-- occurrences.
--
-- A list over a member returning one value. What gathers its values, a list, a set, an array or any
-- Iterable, is a list to graphql-java. A member returning one record of the field's own table is the
-- keys rule's.
SELECT v.graph_name, el.source_name, el.source_line, el.source_column,
       'LIST_OVER_ONE_VALUE' AS code, CAST(NULL AS VARCHAR) AS detail, 'occurrence-values' AS stage
  FROM graphitron_occurrence_binding_value v
  JOIN graphitron_occurrence o ON o.graph_name = v.graph_name AND o.coordinate = v.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN code_read_slot s
    ON s.source_name = v.slot_source_name AND s.class_name = v.slot_class_name
   AND s.method_name = v.slot_method_name AND s.descriptor = v.slot_descriptor
  JOIN code_type ct
    ON ct.source_name = s.source_name AND ct.type_name = s.slot_type AND ct.container = 'SINGLE'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE v.graph_name = ?1 AND f.is_list
   AND (s.erased_class IS NOT NULL OR EXISTS (SELECT 1 FROM (VALUES ('boolean', 'java.lang.Boolean'), ('byte', 'java.lang.Byte'),
                                         ('char', 'java.lang.Character'), ('short', 'java.lang.Short'),
                                         ('int', 'java.lang.Integer'), ('long', 'java.lang.Long'),
                                         ('float', 'java.lang.Float'), ('double', 'java.lang.Double'))
                          b (prim, boxed)
                                            WHERE b.prim = s.slot_type))
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field ef
                    WHERE ef.graph_name = f.graph_name AND ef.type_name = f.type_name
                      AND ef.field_name = f.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key k
                    WHERE k.graph_name = v.graph_name AND k.coordinate = v.coordinate)
 GROUP BY v.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- One scalar over a member returning another class than the scalar's own: the class itself, the
-- primitive it boxes or a class declaring it a supertype is what the field holds, and a scalar of
-- java.lang.Object holds anything. A node id encodes what is read and is judged below.
SELECT v.graph_name, el.source_name, el.source_line, el.source_column,
       'MEMBER_TYPE_DISAGREES' AS code, MIN(s.class_name || '.' || s.method_name || '() returns ' || s.slot_type || ', and ' || f.named_type || ' is ' || sc.java_class) AS detail, 'occurrence-values' AS stage
  FROM graphitron_occurrence_binding_value v
  JOIN graphitron_occurrence o ON o.graph_name = v.graph_name AND o.coordinate = v.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN code_read_slot s
    ON s.source_name = v.slot_source_name AND s.class_name = v.slot_class_name
   AND s.method_name = v.slot_method_name AND s.descriptor = v.slot_descriptor
  JOIN graphitron_scalar_class sc
    ON sc.graph_name = f.graph_name AND sc.type_name = f.named_type AND sc.java_class <> 'java.lang.Object'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE v.graph_name = ?1 AND NOT f.is_list
   AND s.slot_type <> sc.java_class AND COALESCE(s.erased_class, '') <> sc.java_class
   AND (RIGHT(s.slot_type, 2) = '[]' OR (s.erased_class IS NOT NULL OR EXISTS (SELECT 1 FROM (VALUES ('boolean', 'java.lang.Boolean'), ('byte', 'java.lang.Byte'),
                                         ('char', 'java.lang.Character'), ('short', 'java.lang.Short'),
                                         ('int', 'java.lang.Integer'), ('long', 'java.lang.Long'),
                                         ('float', 'java.lang.Float'), ('double', 'java.lang.Double'))
                          b (prim, boxed)
                                            WHERE b.prim = s.slot_type)))
   AND NOT EXISTS (SELECT 1 FROM (VALUES ('boolean', 'java.lang.Boolean'), ('byte', 'java.lang.Byte'),
                                         ('char', 'java.lang.Character'), ('short', 'java.lang.Short'),
                                         ('int', 'java.lang.Integer'), ('long', 'java.lang.Long'),
                                         ('float', 'java.lang.Float'), ('double', 'java.lang.Double'))
                          b (prim, boxed)
                    WHERE b.prim = s.slot_type AND b.boxed = sc.java_class)
   AND NOT EXISTS (SELECT 1 FROM code_class_declared_supertype u
                    WHERE u.source_name = s.source_name AND u.class_name = s.erased_class
                      AND u.supertype_name = sc.java_class)
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim nid
                    WHERE nid.graph_name = f.graph_name AND nid.coordinate = f.coordinate AND nid.kind = 'NODE_ID')
 GROUP BY v.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- One enum value or one object over a member returning several.
SELECT v.graph_name, el.source_name, el.source_line, el.source_column,
       'MEMBER_TYPE_DISAGREES' AS code, MIN(s.class_name || '.' || s.method_name || '() returns ' || s.slot_type || ', and the field declares one ' || f.named_type) AS detail, 'occurrence-values' AS stage
  FROM graphitron_occurrence_binding_value v
  JOIN graphitron_occurrence o ON o.graph_name = v.graph_name AND o.coordinate = v.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN code_read_slot s
    ON s.source_name = v.slot_source_name AND s.class_name = v.slot_class_name
   AND s.method_name = v.slot_method_name AND s.descriptor = v.slot_descriptor
  JOIN graphitron_type gt
    ON gt.graph_name = f.graph_name AND gt.type_name = f.named_type AND gt.kind <> 'SCALAR'
  JOIN code_type ct
    ON ct.source_name = s.source_name AND ct.type_name = s.slot_type
   AND COALESCE(ct.container, 'MANY') <> 'SINGLE'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE v.graph_name = ?1 AND NOT f.is_list
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field ef
                    WHERE ef.graph_name = f.graph_name AND ef.type_name = f.type_name
                      AND ef.field_name = f.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key k
                    WHERE k.graph_name = v.graph_name AND k.coordinate = v.coordinate)
 GROUP BY v.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A node id over a member that does not return the node's one key column in its class: the id encodes
-- what is read. A key of several columns is no one member's, whatever it returns.
SELECT v.graph_name, el.source_name, el.source_line, el.source_column,
       'MEMBER_TYPE_DISAGREES' AS code,
       MIN(s.class_name || '.' || s.method_name || '() returns ' || s.slot_type || ', and '
           || CASE WHEN k.key_columns > 1
                   THEN 'the key of ' || nid.named || ' has ' || k.key_columns || ' columns'
                   ELSE 'key column ' || k.column_name || ' of ' || nid.named || ' is ' || k.binding_type
              END) AS detail, 'occurrence-values' AS stage
  FROM graphitron_occurrence_binding_value v
  JOIN graphitron_occurrence o ON o.graph_name = v.graph_name AND o.coordinate = v.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_binding_claim nid
    ON nid.graph_name = f.graph_name AND nid.coordinate = f.coordinate AND nid.kind = 'NODE_ID'
  JOIN (SELECT kc.graph_name, kc.type_name, COUNT(*) AS key_columns,
               MIN(kc.column_name) AS column_name, MIN(c.binding_type) AS binding_type
          FROM graphitron_node_keycolumn kc
          JOIN sql_column c
            ON c.source_name = kc.table_source_name AND c.table_schema = kc.table_schema
           AND c.table_name = kc.table_name AND c.column_name = kc.column_name
         WHERE kc.graph_name = ?1
         GROUP BY kc.graph_name, kc.type_name) k
    ON k.graph_name = nid.graph_name AND k.type_name = nid.named
  JOIN code_read_slot s
    ON s.source_name = v.slot_source_name AND s.class_name = v.slot_class_name
   AND s.method_name = v.slot_method_name AND s.descriptor = v.slot_descriptor
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE v.graph_name = ?1 AND NOT f.is_list
   AND (k.key_columns > 1 OR COALESCE(s.erased_class, s.slot_type) <> k.binding_type
        AND NOT EXISTS (SELECT 1 FROM (VALUES ('boolean', 'java.lang.Boolean'), ('byte', 'java.lang.Byte'),
                                         ('char', 'java.lang.Character'), ('short', 'java.lang.Short'),
                                         ('int', 'java.lang.Integer'), ('long', 'java.lang.Long'),
                                         ('float', 'java.lang.Float'), ('double', 'java.lang.Double'))
                          b (prim, boxed)
                         WHERE b.prim = s.slot_type AND b.boxed = k.binding_type))
 GROUP BY v.graph_name, el.source_name, el.source_line, el.source_column
