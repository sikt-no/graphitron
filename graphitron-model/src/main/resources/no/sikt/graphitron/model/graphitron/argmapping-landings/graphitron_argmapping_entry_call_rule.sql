-- A written argMapping entry binding a parameter to a path, under each occurrence of the field,
-- argument or input field its directive is written on. A path names arguments and input fields, or,
-- after an @outbox's $result, the fields of what the call returns. Any other context binds
-- something else, and a path element's mapping binds a table.
SELECT p.graph_name,
       p.coordinate,
       p.directive_name,
       p.ordinal,
       p.owner,
       p.target_kind,
       p.target_name,
       c.coordinate AS call_coordinate
  FROM graphitron_argmapping_pair p
  JOIN graphitron_argmapping_site s
    ON s.graph_name = p.graph_name AND s.coordinate = p.coordinate
   AND s.directive_name = p.directive_name AND s.ordinal = p.ordinal AND s.owner = p.owner
  JOIN graphitron_occurrence c
    ON c.graph_name = s.graph_name AND c.element_coordinate = s.coordinate
 WHERE p.graph_name = ?1 AND ((p.context = 'ARGUMENT'
        OR (s.directive_name = 'outbox' AND p.context = 'RESULT' AND p.path_segments > 0))
   AND s.directive_name IN ('service', 'routine', 'condition', 'outbox')
   AND s.kind = 'ROOT')
UNION ALL
-- A @construct's entry filling a slot from a path in its parent, under each occurrence of the construct
-- field: the field is the call, and its occurrence's parent, a row or an object, is where the path is
-- looked up, which occurrence-bindings lands once the depths have said which.
SELECT p.graph_name,
       p.coordinate,
       p.directive_name,
       p.ordinal,
       p.owner,
       p.target_kind,
       p.target_name,
       c.coordinate AS call_coordinate
  FROM graphitron_argmapping_pair p
  JOIN graphitron_occurrence c
    ON c.graph_name = p.graph_name AND c.element_coordinate = p.coordinate
 WHERE p.graph_name = ?1 AND (p.directive_name = 'construct' AND p.context = 'ROW' AND c.kind = 'FIELD')
