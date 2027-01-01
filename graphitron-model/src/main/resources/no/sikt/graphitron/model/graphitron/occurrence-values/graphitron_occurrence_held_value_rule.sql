-- Held value rule: what the member or the getter each held read calls delivers, the two sources read into
-- one vocabulary. An array and whatever gathers many, a List<?> that says so and not of what among them,
-- deliver MANY; a primitive is its box; a type variable erases to nothing and delivers UNKNOWN.
SELECT r.graph_name, r.coordinate, r.class_name, r.method_name, r.declared_type,
       CASE WHEN r.is_array OR r.delivery = 'MANY' OR dc.container_class IS NOT NULL THEN 'MANY'
            WHEN r.erased_class IS NOT NULL OR b.boxed IS NOT NULL THEN 'ONE'
            ELSE 'UNKNOWN' END AS delivery,
       CASE WHEN r.is_array THEN r.declared_type ELSE COALESCE(r.erased_class, b.boxed) END AS value_class,
       CASE WHEN r.is_array THEN COALESCE(b.boxed, r.component)
            WHEN r.delivery = 'MANY' THEN r.element_class END AS element_class
  FROM (SELECT d.*, RIGHT(d.declared_type, 2) = '[]' AS is_array,
               CASE WHEN RIGHT(d.declared_type, 2) = '[]'
                    THEN LEFT(d.declared_type, CHAR_LENGTH(d.declared_type) - 2)
                    ELSE d.declared_type END AS component
          FROM (SELECT h.graph_name, h.coordinate, COALESCE(s.class_name, m.class_name) AS class_name,
                       COALESCE(s.method_name, m.method_name) AS method_name,
                       COALESCE(s.slot_type, m.result_type) AS declared_type,
                       COALESCE(s.erased_class, m.result_erased_class) AS erased_class,
                       COALESCE(s.element_class, m.result_element_class) AS element_class,
                       COALESCE(s.delivery, m.result_delivery) AS delivery
                  FROM graphitron_occurrence_held_read h
                  LEFT JOIN (graphitron_occurrence_binding_value v
                             JOIN code_read_slot s
                               ON s.source_name = v.slot_source_name AND s.class_name = v.slot_class_name
                              AND s.method_name = v.slot_method_name AND s.descriptor = v.slot_descriptor)
                    ON v.graph_name = h.graph_name AND v.coordinate = h.coordinate AND h.answered_by = 'MEMBER'
                  LEFT JOIN (graphitron_occurrence_call_method cm
                             JOIN code_method m
                               ON m.source_name = cm.method_source_name AND m.class_name = cm.method_class_name
                              AND m.method_name = cm.method_name AND m.descriptor = cm.method_descriptor)
                    ON cm.graph_name = h.graph_name AND cm.coordinate = h.coordinate AND cm.call_kind = 'GETTER'
                   AND h.answered_by = 'GETTER'
                 WHERE h.graph_name = ?1 AND h.answered_by IN ('MEMBER', 'GETTER')
                   AND COALESCE(s.class_name, m.class_name) IS NOT NULL) d) r
  LEFT JOIN code_delivery_container dc ON dc.container_class = r.erased_class AND dc.multiplies
  LEFT JOIN (VALUES ('boolean', 'java.lang.Boolean'), ('byte', 'java.lang.Byte'), ('char', 'java.lang.Character'),
                    ('short', 'java.lang.Short'), ('int', 'java.lang.Integer'), ('long', 'java.lang.Long'),
                    ('float', 'java.lang.Float'), ('double', 'java.lang.Double')) b (prim, boxed)
    ON b.prim = r.component
