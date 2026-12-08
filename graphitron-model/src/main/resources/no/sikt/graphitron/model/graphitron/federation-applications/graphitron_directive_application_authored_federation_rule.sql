-- Every application an author wrote of a directive the federation link brings in, at a coordinate the
-- emitted population holds, resolved to its definition under the name the graph sees it by: the
-- first application of a directive that does not repeat, every application of one that does, as
-- @key and @tag do.
SELECT d.graph_name,
       d.coordinate,
       d.directive_name,
       d.ordinal,
       'FEDERATION' AS definition_origin,
       d.source_name,
       d.source_line,
       d.source_column
  FROM graphql_directive_application d
  JOIN graphitron_element e ON e.graph_name = d.graph_name AND e.coordinate = d.coordinate
  JOIN graphitron_directive g ON g.graph_name = d.graph_name AND g.directive_name = d.directive_name
 WHERE d.graph_name = ?1 AND (g.origin = 'FEDERATION' AND (g.repeatable OR d.ordinal = 0))
