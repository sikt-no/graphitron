-- A GENERIC handler naming the client exception the run emits reads graphql-java's contract, its
-- superclass's, since no classpath holds the class before its first compile; any other class it
-- names is the class the graph resolves the name to. A DATABASE handler reads the SQLException it
-- matches, and a VALIDATION handler the GraphQLError it hands over. A name the graph resolves to no
-- class has no row.
SELECT h.graph_name,
       h.source_name,
       h.source_line,
       h.source_column,
       'CONTRACT' AS kind,
       'graphql.GraphqlErrorException' AS class_name,
       CAST(NULL AS VARCHAR) AS class_source_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_error_handler_entry h
  JOIN graphitron_ast_error_generic_handler_entry g ON h.graph_name = g.graph_name AND h.source_name = g.source_name
   AND h.source_line = g.source_line AND h.source_column = g.source_column
  JOIN store_graph_output o ON o.graph_name = h.graph_name
 WHERE h.graph_name = ?1 AND (h.handler = 'GENERIC' AND g.class_name = o.output_package || '.schema.GraphitronClientException')
UNION ALL
SELECT h.graph_name,
       h.source_name,
       h.source_line,
       h.source_column,
       'CLASS' AS kind,
       k.class_name,
       k.source_name AS class_source_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_error_handler_entry h
  JOIN graphitron_ast_error_generic_handler_entry g ON h.graph_name = g.graph_name AND h.source_name = g.source_name
   AND h.source_line = g.source_line AND h.source_column = g.source_column
  JOIN code_graph_class k ON k.graph_name = h.graph_name AND k.class_name = g.class_name
 WHERE h.graph_name = ?1 AND (h.handler = 'GENERIC'
   AND NOT EXISTS (SELECT 1 FROM store_graph_output o
                    WHERE o.graph_name = h.graph_name
                      AND g.class_name = o.output_package || '.schema.GraphitronClientException'))
UNION ALL
SELECT h.graph_name,
       h.source_name,
       h.source_line,
       h.source_column,
       'CLASS' AS kind,
       k.class_name,
       k.source_name AS class_source_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_error_handler_entry h
  JOIN code_graph_class k ON k.graph_name = h.graph_name AND k.class_name = 'java.sql.SQLException'
 WHERE h.graph_name = ?1 AND (h.handler = 'DATABASE')
UNION ALL
SELECT h.graph_name,
       h.source_name,
       h.source_line,
       h.source_column,
       'CONTRACT' AS kind,
       'graphql.GraphQLError' AS class_name,
       CAST(NULL AS VARCHAR) AS class_source_name, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_error_handler_entry h
 WHERE h.graph_name = ?1 AND (h.handler = 'VALIDATION')
