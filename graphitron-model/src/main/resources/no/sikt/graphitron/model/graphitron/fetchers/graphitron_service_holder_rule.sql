-- An instance method's class, and of its buildable constructors the widest. A static method runs on
-- no object, and a class with no buildable constructor has no row; graphitron_entry_defect says so.
SELECT s.graph_name,
       s.type_name,
       s.field_name,
       b.source_name AS constructor_source_name,
       b.class_name AS constructor_class_name,
       b.descriptor AS constructor_descriptor, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_producer_service s
  JOIN code_method m
    ON m.source_name = s.method_source_name AND m.class_name = s.method_class_name
   AND m.method_name = s.method_name AND m.descriptor = s.method_descriptor
  JOIN code_constructor b
    ON b.source_name = s.method_source_name AND b.class_name = s.method_class_name
   AND b.is_buildable
 WHERE s.graph_name = ?1 AND (NOT m.is_static
   AND NOT EXISTS (SELECT 1 FROM code_constructor w
                    WHERE w.source_name = b.source_name AND w.class_name = b.class_name
                      AND w.is_buildable AND w.width > b.width))
