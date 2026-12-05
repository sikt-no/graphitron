-- One step of the node rule, from the nodes at the depth ?2 binds to the depth ?3 binds: each
-- condition one step beneath a combinator reached at the depth above, named by the field taken and,
-- under anyOf or allOf, the element's index. A lone condition written where a list belongs is the
-- list of one the specification coerces it to. The stage applies it a depth at a time from the roots
-- graphitron_assert_type_node_start_rule states until a step reaches nothing; a literal sits inside
-- the one above it, so the tree ends without a guard and no step states a row an earlier one held.
SELECT n.graph_name, n.coordinate, n.ordinal, n.node_path || '.not' AS node_path, n.node_path AS parent_path,
       c.operator, c.type_name,
       c.source_name, c.source_line, c.source_column, CAST(?3 AS INT) AS depth
  FROM graphitron_assert_type_node n
  JOIN graphitron_assert_type_condition p
    ON p.graph_name = n.graph_name AND p.source_name = n.source_name
   AND p.source_line = n.source_line AND p.source_column = n.source_column
  JOIN graphitron_assert_type_condition c
    ON c.graph_name = p.graph_name AND c.source_name = p.source_name
   AND c.source_line = p.field_line AND c.source_column = p.field_column
 WHERE n.graph_name = ?1 AND n.depth = ?2 AND p.field_name = 'not' AND p.field_kind = 'OBJECT'
UNION ALL
SELECT n.graph_name, n.coordinate, n.ordinal, n.node_path || '.' || p.field_name || '.' || CAST(e.position AS VARCHAR),
       n.node_path,
       c.operator, c.type_name,
       c.source_name, c.source_line, c.source_column, CAST(?3 AS INT)
  FROM graphitron_assert_type_node n
  JOIN graphitron_assert_type_condition p
    ON p.graph_name = n.graph_name AND p.source_name = n.source_name
   AND p.source_line = n.source_line AND p.source_column = n.source_column
  JOIN graphql_ast_value_entry e
    ON e.graph_name = p.graph_name AND e.source_name = p.source_name
   AND e.parent_line = p.field_line AND e.parent_column = p.field_column
  JOIN graphitron_assert_type_condition c
    ON c.graph_name = e.graph_name AND c.source_name = e.source_name
   AND c.source_line = e.source_line AND c.source_column = e.source_column
 WHERE n.graph_name = ?1 AND n.depth = ?2 AND p.field_name IN ('anyOf', 'allOf') AND p.field_kind = 'LIST'
   AND e.kind = 'OBJECT'
UNION ALL
SELECT n.graph_name, n.coordinate, n.ordinal, n.node_path || '.' || p.field_name || '.0', n.node_path,
       c.operator, c.type_name,
       c.source_name, c.source_line, c.source_column, CAST(?3 AS INT)
  FROM graphitron_assert_type_node n
  JOIN graphitron_assert_type_condition p
    ON p.graph_name = n.graph_name AND p.source_name = n.source_name
   AND p.source_line = n.source_line AND p.source_column = n.source_column
  JOIN graphitron_assert_type_condition c
    ON c.graph_name = p.graph_name AND c.source_name = p.source_name
   AND c.source_line = p.field_line AND c.source_column = p.field_column
 WHERE n.graph_name = ?1 AND n.depth = ?2 AND p.field_name IN ('anyOf', 'allOf') AND p.field_kind = 'OBJECT'
