-- Source key member rule: the rows the occurrence-bindings stage stages for
-- graphitron_occurrence_source_key_subject, and for graphitron_occurrence_source_key where the key
-- table has the key,
-- for a child producer taking its keys through a member of its source's class. The one candidate
-- hands over the key's records, keyed on their table's primary key, by whose key the candidate
-- states. A key table with no primary key leaves a subject with no key, which
-- KEY_TABLE_WITHOUT_PRIMARY_KEY refuses at the field; no reader takes a key off it.
-- One row per producer, whatever its needs: the lifts its query starts from the key, one per need,
-- are graphitron_occurrence_lift_source_rule's, and a service starts none.
SELECT p.graph_name,
       p.coordinate,
       'ACCESSOR' AS read,
       CASE WHEN s.delivery = 'MANY' THEN 'MANY' ELSE 'ONE' END AS arity,
       c.table_source_name AS key_source_name,
       c.table_schema AS key_schema,
       c.table_name AS key_table,
       k.constraint_name AS key_constraint,
       c.key_of
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_source_key_candidate c
    ON c.graph_name = p.graph_name AND c.coordinate = p.coordinate
  JOIN code_read_slot s
    ON s.source_name = c.slot_source_name AND s.class_name = c.slot_class_name
   AND s.method_name = c.slot_method_name AND s.descriptor = c.slot_descriptor
  LEFT JOIN sql_constraint k
    ON k.source_name = c.table_source_name AND k.table_schema = c.table_schema
   AND k.table_name = c.table_name AND k.constraint_type = 'PRIMARY KEY'
 WHERE p.graph_name = ?1 AND p.start = 'CHILD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key_candidate c2
                    WHERE c2.graph_name = c.graph_name AND c2.coordinate = c.coordinate
                      AND (c2.slot_source_name <> c.slot_source_name
                           OR c2.slot_class_name <> c.slot_class_name
                           OR c2.slot_method_name <> c.slot_method_name
                           OR c2.slot_descriptor <> c.slot_descriptor))
