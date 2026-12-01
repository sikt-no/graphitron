-- A node this subgraph fetches by its id: resolvable, and its own id binding the node id at the
-- node's table. An id carrying @field reads a column instead and encodes no node id, so its node is
-- not fetched by id; a stub another subgraph owns is not either.
SELECT n.graph_name,
       n.type_name,
       tt.table_source_name,
       tt.table_schema,
       tt.table_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_node n
  JOIN graphitron_tabletype tt ON tt.graph_name = n.graph_name AND tt.type_name = n.type_name
  JOIN graphitron_occurrence_binding b
    ON b.graph_name = n.graph_name AND b.coordinate = n.type_name || '.id'
   AND b.bound = tt.table_schema || '.' || tt.table_name AND b.kind = 'NODE_ID'
 WHERE n.graph_name = ?1 AND (n.resolvable)
