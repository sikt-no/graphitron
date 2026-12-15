-- The values a type a @construct builds holds: one per slot its fields read, however many fields read
-- it, placed in the order the fields are declared and each field's slots are read, as the Java type every
-- fill of the slot gives, as graphitron_field_slot_fill_type states them: a column under every nesting
-- occurrence of the type, and a text wherever a construct writes one. A slot whose fills disagree has no
-- component; NESTING_SLOT_TYPES_DIFFER refuses it.
SELECT c.graph_name, c.type_name, c.slot,
       CAST(ROW_NUMBER() OVER (PARTITION BY c.graph_name, c.type_name
                               ORDER BY c.first_ordinal, c.first_position, c.slot) - 1 AS INT) AS position,
       c.java_type
  FROM (SELECT f.graph_name, f.type_name, s.spelling AS slot, MIN(f.ordinal) AS first_ordinal,
               MIN(s.position) AS first_position, MIN(ft.value_type) AS java_type
          FROM graphitron_field_slot_fill_type ft
          JOIN graphitron_field f ON f.graph_name = ft.graph_name AND f.coordinate = ft.element_coordinate
          JOIN graphitron_element_slot s
            ON s.graph_name = ft.graph_name AND s.coordinate = ft.element_coordinate AND s.position = ft.position
         WHERE ft.graph_name = ?1 AND (EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                                                 JOIN graphitron_field rf
                                                   ON rf.graph_name = bc.graph_name AND rf.coordinate = bc.coordinate
                                                WHERE bc.graph_name = ft.graph_name AND bc.kind = 'CONSTRUCT'
                                                  AND rf.named_type = f.type_name))
         GROUP BY f.graph_name, f.type_name, s.spelling
        HAVING COUNT(DISTINCT ft.value_type) = 1) c
 WHERE c.graph_name = ?1 AND (TRUE)
