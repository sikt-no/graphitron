-- A producer that hands back a value, a service, a write or a routine, at a root or below one,
-- returning a type with exactly one errors field. A type with two is a defect, and one with none is a
-- plain object. An errors field on a type no such producer returns is read off the value like any other.
-- A producer that hands back a value, a service, a write or a routine, at a root or below one,
-- returning a type with exactly one errors field. A type with two is a defect, and one with none is a
-- plain object. An errors field on a type no such producer returns is read off the value like any other.
SELECT p.graph_name,
       p.type_name,
       p.field_name,
       p.kind,
       ft.target_type_name AS outcome_type_name,
       ef.field_name AS errors_field_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_producer p
  JOIN graphitron_field_target ft
    ON ft.graph_name = p.graph_name AND ft.type_name = p.type_name AND ft.field_name = p.field_name
  JOIN graphitron_errors_field ef
    ON ef.graph_name = ft.graph_name AND ef.type_name = ft.target_type_name
 WHERE p.graph_name = ?1 AND (p.kind IN ('SERVICE', 'INSERT', 'UPDATE', 'DELETE', 'ROUTINE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field e2
                    WHERE e2.graph_name = ef.graph_name AND e2.type_name = ef.type_name
                      AND e2.field_name <> ef.field_name))
