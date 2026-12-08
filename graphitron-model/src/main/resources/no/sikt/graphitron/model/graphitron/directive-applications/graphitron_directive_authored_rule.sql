-- Every directive a document defines, the bundled vocabulary and the specification documents
-- included: what graphitron_directive_authored holds, with the columns its supertype takes.
SELECT d.graph_name,
       d.directive_name,
       'AUTHORED' AS origin,
       d.repeatable,
       d.description
  FROM graphql_directive d
 WHERE d.graph_name = ?1
