-- Ordering key hop pair rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_ordering_key_hop_pair.
-- The columns a hop joins on, from the side it leaves to the side it lands on: a KEY hop's foreign
-- key's columns in its order, the holding table's on the side it leaves where it runs forward and on
-- the side it lands on where it runs backward; a MATCHED hop's landing primary key's columns in its
-- order, each beside the function result's column of the same name. A run states the hop ?2, after its
-- subtypes.
SELECT h.graph_name, h.coordinate, h.choice, h.bound, h.position, h.hop, rcc.position AS ordinal,
       h.from_source_name, h.from_schema, h.from_table,
       CASE WHEN hk.direction = 'FORWARD' THEN hc.column_name ELSE rfc.column_name END AS from_column,
       h.to_source_name, h.to_schema, h.to_table,
       CASE WHEN hk.direction = 'FORWARD' THEN rfc.column_name ELSE hc.column_name END AS to_column
  FROM graphitron_occurrence_ordering_key_hop_key hk
  JOIN graphitron_occurrence_ordering_key_hop h
    ON h.graph_name = hk.graph_name AND h.coordinate = hk.coordinate AND h.choice = hk.choice
   AND h.bound = hk.bound AND h.position = hk.position AND h.hop = hk.hop
  JOIN sql_referential_constraint_column rcc
    ON rcc.source_name = hk.constraint_source_name AND rcc.table_schema = hk.constraint_schema
   AND rcc.table_name = hk.constraint_table AND rcc.constraint_name = hk.constraint_name
  JOIN sql_constraint_column hc
    ON hc.source_name = rcc.source_name AND hc.table_schema = rcc.table_schema
   AND hc.table_name = rcc.table_name AND hc.constraint_name = rcc.constraint_name
   AND hc.position = rcc.position
  JOIN sql_constraint_column rfc
    ON rfc.source_name = rcc.referenced_source_name AND rfc.table_schema = rcc.referenced_schema
   AND rfc.table_name = rcc.referenced_table AND rfc.constraint_name = rcc.referenced_constraint_name
   AND rfc.position = rcc.referenced_position
 WHERE hk.graph_name = ?1 AND hk.hop = ?2
UNION ALL
SELECT h.graph_name, h.coordinate, h.choice, h.bound, h.position, h.hop, n.position,
       h.from_source_name, h.from_schema, h.from_table, n.column_name,
       h.to_source_name, h.to_schema, h.to_table, n.to_column
  FROM graphitron_occurrence_ordering_key_hop_matched hm
  JOIN graphitron_occurrence_ordering_key_hop h
    ON h.graph_name = hm.graph_name AND h.coordinate = hm.coordinate AND h.choice = hm.choice
   AND h.bound = hm.bound AND h.position = hm.position AND h.hop = hm.hop
  JOIN sql_name_matched_key_column n
    ON n.source_name = h.from_source_name AND n.table_schema = h.from_schema AND n.table_name = h.from_table
   AND n.to_source_name = h.to_source_name AND n.to_schema = h.to_schema AND n.to_table = h.to_table
 WHERE hm.graph_name = ?1 AND hm.hop = ?2
