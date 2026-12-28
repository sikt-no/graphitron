-- The nodes-served-by-id stage's refusal: a node over a table whose own id reads a column, a @field
-- written on it, rather than binding the node id at the node's table. Such an id encodes no node id,
-- so nothing could fetch the node by it, and a node is a type whose id does: either the @node or the
-- @field is a mistake. A stub and a node inferred from its table's node metadata alike, the id of
-- either encoding and decoding like any node's. A stub is never served, so the test is the binding's
-- kind rather than the absence of a served row. Reported at the id field, the detail the type.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'NODE_ID_READS_A_COLUMN' AS code, n.type_name AS detail, 'nodes-served-by-id' AS stage
  FROM graphitron_node n
  JOIN graphitron_tabletype tt ON tt.graph_name = n.graph_name AND tt.type_name = n.type_name
  JOIN graphitron_occurrence_binding b
    ON b.graph_name = n.graph_name AND b.coordinate = n.type_name || '.id'
   AND b.bound = tt.table_schema || '.' || tt.table_name AND b.kind = 'COLUMN'
  JOIN graphql_ast_element_entry el
    ON el.graph_name = n.graph_name AND el.coordinate = n.type_name || '.id'
 WHERE n.graph_name = ?1
