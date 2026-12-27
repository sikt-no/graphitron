-- Write returning rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_producer_write_returning, the columns of the written table a write's RETURNING
-- carries, once graphitron_occurrence_node_id_type_over_table has decided which node every id belongs to and
-- graphitron_occurrence_identifying_write_clause, staged just before, which columns an update or a
-- delete matches on. The written table's primary key, which every further read of the written rows
-- lifts them by.
SELECT w.graph_name, w.coordinate, kc.column_name, w.table_source_name, w.table_schema, w.table_name
  FROM graphitron_occurrence_producer_write w
  JOIN sql_constraint k
    ON k.source_name = w.table_source_name AND k.table_schema = w.table_schema
   AND k.table_name = w.table_name AND k.constraint_type = 'PRIMARY KEY'
  JOIN sql_constraint_column kc
    ON kc.source_name = k.source_name AND kc.table_schema = k.table_schema
   AND kc.table_name = k.table_name AND kc.constraint_name = k.constraint_name
 WHERE w.graph_name = ?1
UNION
-- The key columns of the node graphitron_occurrence_node_id_type_over_table decided for an id the write's field,
-- or a field of the object it returns, carries, where that node's key lies in the written table: the
-- id is encoded off the written row. An id of several node types decodes by each member's key and
-- encodes off no one row, so it adds nothing beyond the primary key. The key columns the primary key
-- already holds come out once. Each arm reads one of the two places the id can sit, so every lookup
-- probes an index on its graph.
--
-- On the write's own field:
SELECT w.graph_name, w.coordinate, nk.column_name, w.table_source_name, w.table_schema, w.table_name
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence_node_id_type_over_table t
    ON t.graph_name = w.graph_name AND t.coordinate = w.coordinate
  JOIN graphitron_node_keycolumn nk
    ON nk.graph_name = t.graph_name AND nk.type_name = t.node_type_name
 WHERE w.graph_name = ?1
   AND nk.table_source_name = w.table_source_name AND nk.table_schema = w.table_schema
   AND nk.table_name = w.table_name
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_several_types s
                    WHERE s.graph_name = t.graph_name AND s.coordinate = t.coordinate)
UNION
-- on a field of the object the write returns:
SELECT w.graph_name, w.coordinate, nk.column_name, w.table_source_name, w.table_schema, w.table_name
  FROM graphitron_occurrence_producer_write w
  JOIN graphitron_occurrence o
    ON o.graph_name = w.graph_name AND o.parent_coordinate = w.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_occurrence_node_id_type_over_table t
    ON t.graph_name = o.graph_name AND t.coordinate = o.coordinate
  JOIN graphitron_node_keycolumn nk
    ON nk.graph_name = t.graph_name AND nk.type_name = t.node_type_name
 WHERE w.graph_name = ?1
   AND nk.table_source_name = w.table_source_name AND nk.table_schema = w.table_schema
   AND nk.table_name = w.table_name
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_several_types s
                    WHERE s.graph_name = t.graph_name AND s.coordinate = t.coordinate)
UNION
-- The columns an update or a delete matches its rows on, its WHERE: the key its input covers, which the
-- rows written are matched back to the inputs by, and every column it filters on beside it.
SELECT c.graph_name, c.coordinate, c.column_name, c.table_source_name, c.table_schema, c.table_name
  FROM graphitron_occurrence_identifying_write_clause c
 WHERE c.graph_name = ?1 AND c.clause = 'WHERE'
