-- Occurrence producer rule: the rows the occurrence-producers stage writes into graphitron_occurrence_producer.
-- What each producing occurrence runs, today read off the field-keyed producer relations through the
-- occurrence's declared field, so a field produces at every occurrence of it as it does today. A
-- connection's count and facets are the connection model's to state on this relation, not this rule's.
SELECT o.graph_name,
       o.coordinate,
       p.kind,
       CASE WHEN o.parent_coordinate IS NULL
             AND EXISTS (SELECT 1 FROM graphql_root_operation r
                          WHERE r.graph_name = f.graph_name AND r.type_name = f.type_name)
            THEN 'ROOT' ELSE 'CHILD' END AS start,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_producer p
    ON p.graph_name = f.graph_name AND p.type_name = f.type_name AND p.field_name = f.field_name
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD' AND p.kind NOT IN ('COUNT', 'FACETS')
