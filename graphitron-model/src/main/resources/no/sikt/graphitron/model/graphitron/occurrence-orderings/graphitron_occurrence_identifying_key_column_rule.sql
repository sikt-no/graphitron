-- Identifying key column rule: the rows the occurrence-orderings stage writes into graphitron_occurrence_identifying_key_column.
-- The keys identifying a row of the one table a looked-up single child reads, ranked: its primary key,
-- the node key of the type it returns where that type's table is its own, and each unique key none of
-- whose columns admits NULL, in the order the generated model enumerates them; the child's lookup keys
-- must cover one. An order's completion is the order's own, graphitron_order_completion. Stated at the occurrence
-- rather than the table because the ranking includes the node key of the type the occurrence returns,
-- a type-grain fact, so the pick is only decided where table and type meet; whether a unique key
-- identifies a row is the key's own, sql_constraint.identifies_row.
SELECT t.graph_name, t.coordinate, t.bound, -2 AS rank, cc.position, 'PRIMARY_KEY' AS key_kind,
       pk.constraint_name AS key_name, cc.source_name AS table_source_name, cc.table_schema, cc.table_name,
       cc.column_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_binding_table t
  JOIN sql_primary_key pk
    ON pk.source_name = t.table_source_name AND pk.table_schema = t.table_schema
   AND pk.table_name = t.table_name
  JOIN sql_constraint_column cc
    ON cc.source_name = pk.source_name AND cc.table_schema = pk.table_schema
   AND cc.table_name = pk.table_name AND cc.constraint_name = pk.constraint_name
 WHERE t.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key l
                WHERE l.graph_name = t.graph_name AND l.coordinate = t.coordinate AND l.bound = t.bound)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table x
                    WHERE x.graph_name = t.graph_name AND x.coordinate = t.coordinate AND x.bound <> t.bound)
UNION ALL
SELECT t.graph_name, t.coordinate, t.bound, -1, nk.position, 'NODE_KEY', nk.type_name,
       nk.table_source_name, nk.table_schema, nk.table_name, nk.column_name, CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_binding_table t
  JOIN graphitron_occurrence o ON o.graph_name = t.graph_name AND o.coordinate = t.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_node_keycolumn nk
    ON nk.graph_name = ft.graph_name AND nk.type_name = ft.target_type_name
   AND nk.table_source_name = t.table_source_name AND nk.table_schema = t.table_schema
   AND nk.table_name = t.table_name
 WHERE t.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key l
                WHERE l.graph_name = t.graph_name AND l.coordinate = t.coordinate AND l.bound = t.bound)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table x
                    WHERE x.graph_name = t.graph_name AND x.coordinate = t.coordinate AND x.bound <> t.bound)
UNION ALL
SELECT t.graph_name, t.coordinate, t.bound, c.key_position, cc.position, 'UNIQUE_KEY', c.constraint_name,
       cc.source_name, cc.table_schema, cc.table_name, cc.column_name, CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_binding_table t
  JOIN sql_constraint c
    ON c.source_name = t.table_source_name AND c.table_schema = t.table_schema
   AND c.table_name = t.table_name AND c.constraint_type = 'UNIQUE'
  JOIN sql_constraint_column cc
    ON cc.source_name = c.source_name AND cc.table_schema = c.table_schema
   AND cc.table_name = c.table_name AND cc.constraint_name = c.constraint_name
 WHERE t.graph_name = ?1 AND c.key_position IS NOT NULL AND c.identifies_row
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key l
                WHERE l.graph_name = t.graph_name AND l.coordinate = t.coordinate AND l.bound = t.bound)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table x
                    WHERE x.graph_name = t.graph_name AND x.coordinate = t.coordinate AND x.bound <> t.bound)
