-- Identifying write overlap rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_identifying_write_overlap, off graphitron_occurrence_identifying_write_column
-- just staged. Every column of the written table an update's or a delete's input binds through more
-- than one input field, whatever each binding's role: a KEY, a FILTER or a SET, plain or a node id. On an
-- update a column a node id of the written table's own node drops counts too: the id states the row's
-- value there, so a field setting the column must agree with it, and an update cannot move the row the
-- id names. A delete's DROPPED row counts for nothing, the key alone naming the row. What the write makes of the bindings is its
-- kind's: an update requires every binding given a value to agree, a disagreement failing the call
-- before anything is written; a delete filters on each, a disagreement matching no row.
SELECT c.graph_name, c.coordinate, c.column_name, c.kind,
       CASE WHEN c.kind = 'UPDATE' THEN 'AGREE' ELSE 'FILTER' END AS reading,
       c.table_source_name, c.table_schema, c.table_name
  FROM graphitron_occurrence_identifying_write_column c
 WHERE c.graph_name = ?1 AND (c.role IN ('KEY', 'FILTER', 'SET') OR (c.role = 'DROPPED' AND c.kind = 'UPDATE'))
 GROUP BY c.graph_name, c.coordinate, c.column_name, c.kind, c.table_source_name, c.table_schema, c.table_name
HAVING COUNT(*) > 1
