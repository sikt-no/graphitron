-- Producer connection rule: the rows the occurrence-producers stage writes into graphitron_occurrence_producer_connection.
-- What fills a connection a producing occurrence builds: the CONNECTION subtype of the producer
-- result. The connection type gives the shape, the class and the positions it fills; what fills its
-- count and its facets is the occurrence's own, since two fields returning one connection type can
-- take different arguments and so run different count and facet queries. Read off the occurrence's
-- own children: a field under it whose fetcher counts, or buckets facets, over its statement.
SELECT r.graph_name,
       r.coordinate,
       r.shape,
       ft.wrapper_type_name AS connection_type_name,
       EXISTS (SELECT 1 FROM graphitron_occurrence c
                 JOIN graphitron_field cf ON cf.graph_name = c.graph_name AND cf.coordinate = c.element_coordinate
                 JOIN graphitron_producer cp
                   ON cp.graph_name = cf.graph_name AND cp.type_name = cf.type_name
                  AND cp.field_name = cf.field_name
                WHERE c.graph_name = r.graph_name AND c.parent_coordinate = r.coordinate
                  AND cp.kind = 'COUNT') AS counts,
       EXISTS (SELECT 1 FROM graphitron_occurrence c
                 JOIN graphitron_field cf ON cf.graph_name = c.graph_name AND cf.coordinate = c.element_coordinate
                 JOIN graphitron_producer cp
                   ON cp.graph_name = cf.graph_name AND cp.type_name = cf.type_name
                  AND cp.field_name = cf.field_name
                WHERE c.graph_name = r.graph_name AND c.parent_coordinate = r.coordinate
                  AND cp.kind = 'FACETS') AS faceted,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_producer_result r
  JOIN graphitron_occurrence o ON o.graph_name = r.graph_name AND o.coordinate = r.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
 WHERE r.graph_name = ?1 AND r.shape = 'CONNECTION' AND ft.wrapper_type_name IS NOT NULL
