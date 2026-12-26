-- Which of a graph's table-bound types are nodes, and the wire type id each answers to; a node a
-- @construct builds is graphitron_node_constructed_rule's. A node over a table is a table-bound
-- type that says so with @node, or that implements the Relay Node interface over a table whose
-- generated class publishes node metadata. The type id is tried in three tiers, in order: the id the
-- type's first @node declares, the id the backing class publishes, and the type's own name, which
-- always answers; type_id_origin says which tier did. A node is resolvable unless its first @node
-- says resolvable: false.
--
-- A type carrying @node: its first application, with what that application declares and what the
-- bound table's class publishes beside it.
SELECT tt.graph_name,
       tt.type_name,
       COALESCE(ne.type_id, m.type_id, tt.type_name) AS type_id,
       CASE WHEN ne.type_id IS NOT NULL THEN 'SDL_DECLARED'
            WHEN m.type_id IS NOT NULL THEN 'JOOQ_METADATA'
            ELSE 'TYPE_NAME' END AS type_id_origin,
       CASE WHEN ne.resolvable = FALSE THEN FALSE ELSE TRUE END AS resolvable,
       'TABLE' AS backing
  FROM graphitron_tabletype tt
  JOIN graphql_directive_application a
    ON a.graph_name = tt.graph_name AND a.coordinate = tt.type_name
   AND a.directive_name = 'node' AND a.ordinal = 0
  LEFT JOIN graphitron_ast_node_entry ne
    ON ne.graph_name = a.graph_name AND ne.source_name = a.source_name
   AND ne.source_line = a.source_line AND ne.source_column = a.source_column
  LEFT JOIN sql_node_metadata m
    ON m.source_name = tt.table_source_name AND m.table_schema = tt.table_schema
   AND m.table_name = tt.table_name
 WHERE tt.graph_name = ?1
UNION ALL
-- A type carrying no @node that implements Node over a table whose class publishes node metadata.
SELECT tt.graph_name,
       tt.type_name,
       COALESCE(m.type_id, tt.type_name) AS type_id,
       CASE WHEN m.type_id IS NOT NULL THEN 'JOOQ_METADATA' ELSE 'TYPE_NAME' END AS type_id_origin,
       TRUE AS resolvable,
       'TABLE' AS backing
  FROM graphitron_tabletype tt
  JOIN sql_node_metadata m
    ON m.source_name = tt.table_source_name AND m.table_schema = tt.table_schema
   AND m.table_name = tt.table_name
 WHERE tt.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphql_implements_interface i
                WHERE i.graph_name = tt.graph_name AND i.type_name = tt.type_name
                  AND i.interface_name = 'Node')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application na
                    WHERE na.graph_name = tt.graph_name AND na.coordinate = tt.type_name
                      AND na.directive_name = 'node' AND na.ordinal = 0)
