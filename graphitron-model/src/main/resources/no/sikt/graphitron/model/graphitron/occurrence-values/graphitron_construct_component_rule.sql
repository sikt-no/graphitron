-- The values a type a @construct builds holds: one per slot its fields read, however many fields read
-- it, placed in the order the fields are declared and each field's slots are read, as the Java type every
-- fill of the slot gives under every nesting occurrence of the type. A slot whose fills disagree has no
-- component; NESTING_SLOT_TYPES_DIFFER refuses it.
SELECT c.graph_name, c.type_name, c.slot,
       CAST(ROW_NUMBER() OVER (PARTITION BY c.graph_name, c.type_name
                               ORDER BY c.first_ordinal, c.first_position, c.slot) - 1 AS INT) AS position,
       c.java_type
  FROM (SELECT f.graph_name, f.type_name, s.spelling AS slot, MIN(f.ordinal) AS first_ordinal,
               MIN(s.position) AS first_position, MIN(sc.binding_type) AS java_type
          FROM graphitron_occurrence_nesting n
          JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
          JOIN graphitron_field f ON f.graph_name = m.graph_name AND f.coordinate = m.element_coordinate
          JOIN graphitron_occurrence_slot_fill_column fc
            ON fc.graph_name = m.graph_name AND fc.coordinate = m.coordinate
          JOIN graphitron_element_slot s
            ON s.graph_name = f.graph_name AND s.coordinate = f.coordinate AND s.position = fc.position
          JOIN sql_column sc
            ON sc.source_name = fc.table_source_name AND sc.table_schema = fc.table_schema
           AND sc.table_name = fc.table_name AND sc.column_name = fc.column_name
         WHERE n.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                                                JOIN graphitron_field rf
                                                  ON rf.graph_name = bc.graph_name AND rf.coordinate = bc.coordinate
                                               WHERE bc.graph_name = n.graph_name AND bc.kind = 'CONSTRUCT'
                                                 AND rf.named_type = n.target_type))
         GROUP BY f.graph_name, f.type_name, s.spelling
        HAVING COUNT(DISTINCT sc.binding_type) = 1) c
 WHERE c.graph_name = ?1 AND (TRUE)
