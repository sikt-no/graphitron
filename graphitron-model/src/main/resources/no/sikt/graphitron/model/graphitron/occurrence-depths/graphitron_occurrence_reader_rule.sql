-- How each field occurrence reads what its parent holds, stated once every depth's sources are:
-- graphitron_reader_rule's arms at the occurrence, the shape it reads from taken where the occurrence
-- is. A type holding one shape holds it at every occurrence, so an occurrence reads as
-- graphitron_reader states for its field, the rule's invariant; a type held both ways holds at each
-- occurrence what its source is, and an occurrence of it with no source reads nothing yet. A producer,
-- or a field claiming a producer's kind, fetches rather than reads, as the reader rule leaves it out.
SELECT o.graph_name, o.coordinate,
       CASE
         WHEN r.shape = 'OBJECT' THEN 'ACCESSOR'
         WHEN EXISTS (SELECT 1 FROM graphitron_directive_application d
                       WHERE d.graph_name = f.graph_name AND d.coordinate = f.coordinate
                         AND d.directive_name = 'externalField') THEN 'EXPRESSION'
         WHEN tt.kind IN ('SCALAR', 'ENUM') THEN 'COLUMN'
         ELSE 'NESTED'
       END AS reads,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_result r ON r.graph_name = f.graph_name AND r.type_name = f.type_name
  LEFT JOIN graphitron_occurrence_source s
    ON s.graph_name = o.graph_name AND s.coordinate = o.coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  LEFT JOIN graphitron_type tt
    ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD'
   AND (NOT EXISTS (SELECT 1 FROM graphitron_result r2
                     WHERE r2.graph_name = r.graph_name AND r2.type_name = r.type_name
                       AND r2.shape <> r.shape)
        OR r.shape = CASE s.kind WHEN 'TABLE' THEN 'ROW' WHEN 'OBJECT' THEN 'OBJECT' END)
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer p
                    WHERE p.graph_name = f.graph_name AND p.type_name = f.type_name
                      AND p.field_name = f.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim c
                     JOIN graphitron_claim_kind ck ON ck.kind = c.kind AND ck.family = 'PRODUCER'
                    WHERE c.graph_name = f.graph_name AND c.coordinate = f.coordinate)
   -- A union or interface under a row with no table-bound participant reads nothing off the row, as
   -- graphitron_reader_rule says.
   AND NOT (r.shape = 'ROW' AND tt.kind IN ('INTERFACE', 'UNION')
            AND NOT EXISTS (SELECT 1 FROM graphitron_type_member m
                              JOIN graphitron_tabletype b
                                ON b.graph_name = m.graph_name AND b.type_name = m.member_type_name
                             WHERE m.graph_name = tt.graph_name AND m.container_name = tt.type_name)
            AND NOT EXISTS (SELECT 1 FROM graphitron_type_member m
                              JOIN graphitron_directive_application d
                                ON d.graph_name = m.graph_name AND d.coordinate = m.member_type_name
                               AND d.directive_name = 'table'
                             WHERE m.graph_name = tt.graph_name AND m.container_name = tt.type_name))
