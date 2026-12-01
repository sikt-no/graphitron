-- Filtering tenant slot rule: the slots that only filter, the rows the occurrence-tenants stage writes
-- into graphitron_occurrence_tenant_slot_filtering after the slots it reads. For example
-- Query.filmActorsWhere(filter.actors:), a list of FilmActor ids beside the required filter.filmId on
-- film_actor, only filters inside the tenant filter.filmId decides.
-- A node id under a root read that a request may leave out or send through a list, whose filter, on
-- every table it compares the id on, sits beside a required tenant-column value's filter comparing that
-- table's own tenant column, both predicates graphitron's own: the two are ANDed, so a row whose id
-- names another tenant carries that tenant in the column the required value compares and matches
-- nothing. The id only filters, and the required value decides. A lookup key decides whatever stands
-- beside it, and a predicate an authored @condition stands in for shows nothing of what it compares.
SELECT s.graph_name,
       s.producer_coordinate,
       s.slot,
       MIN(d.slot) AS deciding_slot,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_tenant_slot s
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = s.graph_name AND p.coordinate = s.producer_coordinate AND p.start = 'ROOT'
   AND p.kind IN ('SELECT', 'LOOKUP')
  JOIN graphitron_occurrence_filter_term ft ON ft.graph_name = s.graph_name AND ft.coordinate = s.coordinate
  JOIN graphitron_occurrence_tenant_slot d
    ON d.graph_name = s.graph_name AND d.producer_coordinate = s.producer_coordinate
   AND d.kind = 'COLUMN' AND d.guaranteed = TRUE
  JOIN graphitron_occurrence_tenant_slot_column dc
    ON dc.graph_name = d.graph_name AND dc.producer_coordinate = d.producer_coordinate AND dc.slot = d.slot
  JOIN graphitron_occurrence_filter_term dt
    ON dt.graph_name = d.graph_name AND dt.coordinate = d.coordinate
   AND dt.table_source_name = ft.table_source_name AND dt.table_schema = ft.table_schema
   AND dt.table_name = ft.table_name AND dc.bound = dt.table_schema || '.' || dt.table_name
 WHERE s.graph_name = ?1 AND s.kind = 'NODE_ID_KEY' AND s.guaranteed = FALSE
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                    WHERE lk.graph_name = s.graph_name AND lk.key_coordinate = s.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = s.graph_name AND ov.coordinate = s.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = d.graph_name AND ov.coordinate = d.coordinate)
   -- On every table the id is compared on, not only this one.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_filter_term other
                    WHERE other.graph_name = s.graph_name AND other.coordinate = s.coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_tenant_slot d2
                                        JOIN graphitron_occurrence_tenant_slot_column dc2
                                          ON dc2.graph_name = d2.graph_name
                                         AND dc2.producer_coordinate = d2.producer_coordinate
                                         AND dc2.slot = d2.slot
                                        JOIN graphitron_occurrence_filter_term dt2
                                          ON dt2.graph_name = d2.graph_name AND dt2.coordinate = d2.coordinate
                                       WHERE d2.graph_name = s.graph_name
                                         AND d2.producer_coordinate = s.producer_coordinate
                                         AND d2.kind = 'COLUMN' AND d2.guaranteed = TRUE
                                         AND dt2.table_source_name = other.table_source_name
                                         AND dt2.table_schema = other.table_schema
                                         AND dt2.table_name = other.table_name
                                         AND dc2.bound = dt2.table_schema || '.' || dt2.table_name
                                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov2
                                                          WHERE ov2.graph_name = d2.graph_name
                                                            AND ov2.coordinate = d2.coordinate)))
 GROUP BY s.graph_name, s.producer_coordinate, s.slot
