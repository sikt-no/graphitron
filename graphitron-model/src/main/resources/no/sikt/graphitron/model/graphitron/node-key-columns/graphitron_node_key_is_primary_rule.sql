-- The nodes whose key is their table's primary key: as many key columns as the primary key has, and
-- each of them one of its columns.
SELECT n.graph_name,
       n.type_name
  FROM graphitron_node n
  JOIN graphitron_tabletype b ON b.graph_name = n.graph_name AND b.type_name = n.type_name
 WHERE n.graph_name = ?1 AND ((SELECT COUNT(*) FROM graphitron_node_keycolumn k
                    WHERE k.graph_name = n.graph_name AND k.type_name = n.type_name)
                = (SELECT COUNT(*) FROM sql_primary_key pk
                     JOIN sql_constraint_column cc
                       ON cc.source_name = pk.source_name AND cc.table_schema = pk.table_schema
                      AND cc.table_name = pk.table_name AND cc.constraint_name = pk.constraint_name
                    WHERE pk.source_name = b.table_source_name AND pk.table_schema = b.table_schema
                      AND pk.table_name = b.table_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_node_keycolumn k
                    WHERE k.graph_name = n.graph_name AND k.type_name = n.type_name
                      AND NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                                       JOIN sql_constraint_column cc
                                         ON cc.source_name = pk.source_name
                                        AND cc.table_schema = pk.table_schema
                                        AND cc.table_name = pk.table_name
                                        AND cc.constraint_name = pk.constraint_name
                                      WHERE pk.source_name = b.table_source_name
                                        AND pk.table_schema = b.table_schema
                                        AND pk.table_name = b.table_name
                                        AND cc.column_name = k.column_name)))
