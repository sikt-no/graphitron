SELECT f.graph_name,
       f.type_name,
       f.field_name,
       'READER' AS side,
       CASE
         WHEN r.shape = 'OBJECT' THEN 'ACCESSOR'
         WHEN EXISTS (SELECT 1 FROM graphitron_directive_application d
                       WHERE d.graph_name = f.graph_name AND d.coordinate = f.coordinate
                         AND d.directive_name = 'externalField') THEN 'EXPRESSION'
         WHEN tt.kind IN ('SCALAR', 'ENUM') THEN 'COLUMN'
         ELSE 'NESTED'
       END AS reads, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_field f
  JOIN graphitron_result r
    ON r.graph_name = f.graph_name AND r.type_name = f.type_name
   AND NOT EXISTS (SELECT 1 FROM graphitron_result r2
                    WHERE r2.graph_name = r.graph_name AND r2.type_name = r.type_name
                      AND r2.shape <> r.shape)
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  LEFT JOIN graphitron_type tt
    ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
 WHERE f.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_producer p
                    WHERE p.graph_name = f.graph_name AND p.type_name = f.type_name
                      AND p.field_name = f.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim c
                     JOIN graphitron_claim_kind ck ON ck.kind = c.kind AND ck.family = 'PRODUCER'
                    WHERE c.graph_name = f.graph_name AND c.coordinate = f.coordinate)
   -- A union or interface under a row is fetched per table-bound participant, so one with none
   -- reads nothing off the row and nothing fetches it: the field is left without a fetcher. Its own
   -- @table does not count, as graphitron_producer_candidate_rule's landing says. Under an object its
   -- value is read off the object. A participant is bound with a table resolved or written.
   AND NOT (r.shape = 'ROW' AND tt.kind IN ('INTERFACE', 'UNION')
            AND NOT EXISTS (SELECT 1 FROM graphitron_type_member m
                              JOIN graphitron_tabletype b
                                ON b.graph_name = m.graph_name AND b.type_name = m.member_type_name
                             WHERE m.graph_name = tt.graph_name AND m.container_name = tt.type_name)
            AND NOT EXISTS (SELECT 1 FROM graphitron_type_member m
                              JOIN graphitron_directive_application d
                                ON d.graph_name = m.graph_name AND d.coordinate = m.member_type_name
                               AND d.directive_name = 'table'
                             WHERE m.graph_name = tt.graph_name AND m.container_name = tt.type_name)))
