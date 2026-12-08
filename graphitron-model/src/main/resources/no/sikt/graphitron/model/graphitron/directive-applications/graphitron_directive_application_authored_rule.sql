-- Every application an author wrote of a directive a document defines, at a coordinate the emitted
-- population holds, resolved to its definition: the first application of a directive that does not
-- repeat, every application of one that does. A repeat stays in graphql_directive_application for
-- assembly's refusal, and an application of a directive defined nowhere resolves to nothing.
SELECT d.graph_name,
       d.coordinate,
       d.directive_name,
       d.ordinal,
       'AUTHORED' AS definition_origin,
       d.source_name,
       d.source_line,
       d.source_column
  FROM graphql_directive_application d
  JOIN graphitron_element e ON e.graph_name = d.graph_name AND e.coordinate = d.coordinate
  JOIN graphitron_directive g ON g.graph_name = d.graph_name AND g.directive_name = d.directive_name
 WHERE d.graph_name = ?1 AND (g.origin = 'AUTHORED' AND (g.repeatable OR d.ordinal = 0))
