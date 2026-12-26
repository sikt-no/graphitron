-- Every type some field's @construct returns, read off the written @construct application and the
-- field's named type alone: the nodes stage reads it before any construct is otherwise stated, so it
-- rests on captured rows only. Whatever else is refused about the construct, its list wrapper or a
-- @table on the type it names, the type is one a construct returns.
SELECT DISTINCT f.graph_name, f.named_type AS type_name
  FROM graphitron_field f
  JOIN graphql_directive_application a
    ON a.graph_name = f.graph_name AND a.coordinate = f.coordinate AND a.directive_name = 'construct'
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type
 WHERE f.graph_name = ?1
