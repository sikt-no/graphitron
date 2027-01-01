-- Held value defect rule: the rows the occurrence-values stage writes into graphitron_entry_defect, at the
-- field, where what the member or the getter it is read by delivers (graphitron_occurrence_held_value) is
-- nothing the field can hold. A name the class does not offer is MEMBER_UNRESOLVED's and has no value,
-- nor has an errors field of a producer's outcome, which the error channel fills. What is unknown, a type
-- variable or the element of a List<?>, disagrees with nothing. Once per field, whatever the occurrences.
--
-- A list over one value. What gathers its values, a list, a set, an array or any Iterable, is a list to
-- graphql-java. A member returning one record of the field's own table is the keys rule's.
SELECT v.graph_name, el.source_name, el.source_line, el.source_column,
       'LIST_OVER_ONE_VALUE' AS code, CAST(NULL AS VARCHAR) AS detail, 'occurrence-values' AS stage
  FROM graphitron_occurrence_held_value v
  JOIN graphitron_occurrence o ON o.graph_name = v.graph_name AND o.coordinate = v.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE v.graph_name = ?1 AND f.is_list AND v.delivery = 'ONE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key k
                    WHERE k.graph_name = v.graph_name AND k.coordinate = v.coordinate)
 GROUP BY v.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- One scalar over another class than the scalar's own: that class or one below it, however far, is what
-- the field holds, and a scalar of java.lang.Object holds anything. A node id encodes what is read and
-- is judged below.
SELECT v.graph_name, el.source_name, el.source_line, el.source_column, 'MEMBER_TYPE_DISAGREES',
       MIN(v.class_name || '.' || v.method_name || '() returns ' || v.declared_type || ', and ' || f.named_type
           || ' is ' || sc.java_class), 'occurrence-values'
  FROM graphitron_occurrence_held_value v
  JOIN graphitron_occurrence o ON o.graph_name = v.graph_name AND o.coordinate = v.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_scalar_class sc
    ON sc.graph_name = f.graph_name AND sc.type_name = f.named_type AND sc.java_class <> 'java.lang.Object'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE v.graph_name = ?1 AND NOT f.is_list AND v.value_class <> sc.java_class
   AND NOT EXISTS (SELECT 1 FROM graphitron_held_class_supertype u
                    WHERE u.graph_name = v.graph_name AND u.class_name = v.value_class
                      AND u.supertype_name = sc.java_class)
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim nid
                    WHERE nid.graph_name = f.graph_name AND nid.coordinate = f.coordinate AND nid.kind = 'NODE_ID')
 GROUP BY v.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- One enum value or one object over several. A connection over what is read is
-- CONNECTION_UNDER_HANDED_RESULT's.
SELECT v.graph_name, el.source_name, el.source_line, el.source_column, 'MEMBER_TYPE_DISAGREES',
       MIN(v.class_name || '.' || v.method_name || '() returns ' || v.declared_type
           || ', and the field declares one ' || f.named_type), 'occurrence-values'
  FROM graphitron_occurrence_held_value v
  JOIN graphitron_occurrence o ON o.graph_name = v.graph_name AND o.coordinate = v.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type gt
    ON gt.graph_name = f.graph_name AND gt.type_name = f.named_type AND gt.kind <> 'SCALAR'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE v.graph_name = ?1 AND NOT f.is_list AND v.delivery = 'MANY'
   AND NOT EXISTS (SELECT 1 FROM graphitron_connection_carrier cc
                    WHERE cc.graph_name = f.graph_name AND cc.coordinate = f.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key k
                    WHERE k.graph_name = v.graph_name AND k.coordinate = v.coordinate)
 GROUP BY v.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A node id over what is not the node's one key column in its class, or a list of ids over several whose
-- class is another: each id encodes what is read. A key of several columns is no one value's, whatever its
-- class. An array's component is spelled without its package, so a class is told by the end of its name.
SELECT v.graph_name, el.source_name, el.source_line, el.source_column, 'MEMBER_TYPE_DISAGREES',
       MIN(v.class_name || '.' || v.method_name || '() returns ' || v.declared_type || ', and '
           || CASE WHEN k.key_columns > 1
                   THEN 'the key of ' || nid.named || ' has ' || k.key_columns || ' columns'
                   ELSE 'key column ' || k.column_name || ' of ' || nid.named || ' is ' || k.binding_type
              END), 'occurrence-values'
  FROM graphitron_occurrence_held_value v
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
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE v.graph_name = ?1
   AND (k.key_columns > 1
        OR NOT f.is_list AND v.value_class <> k.binding_type
        OR f.is_list AND RIGHT('.' || k.binding_type, CHAR_LENGTH(v.element_class) + 1) <> '.' || v.element_class)
 GROUP BY v.graph_name, el.source_name, el.source_line, el.source_column
