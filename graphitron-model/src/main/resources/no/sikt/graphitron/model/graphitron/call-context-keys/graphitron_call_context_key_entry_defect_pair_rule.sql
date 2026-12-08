-- The $context entries the call-context-keys stage refuses: the stage raises the string's defect
-- once per code from these rows, each row's detail a part of that defect's, at the entry's position.
-- A $context pair naming a parameter its call is also given a context key for elsewhere. The
-- detail is the parameter. The string sits in the file its call's reference does.
SELECT k.graph_name,
       k.source_name,
       k.origin_line AS source_line,
       k.origin_column AS source_column,
       k.origin_position AS position,
       'CONTEXT_KEY_DUPLICATE' AS code,
       'call-context-keys' AS stage,
       k.parameter_name AS detail
  FROM graphitron_call_context_key k
 WHERE k.graph_name = ?1 AND (k.origin = 'PAIR' AND NOT k.written_once)
UNION ALL
-- A $context pair whose key fills a parameter of another type elsewhere in the graph, each filling
-- key's type being its graphitron_call_context_key_type row. The detail is the key, this parameter's
-- type and the least of the others.
SELECT k.graph_name,
       k.source_name,
       k.origin_line AS source_line,
       k.origin_column AS source_column,
       k.origin_position AS position,
       'CONTEXT_KEY_TYPE_DISAGREES' AS code,
       'call-context-keys' AS stage,
       k.context_key || ': ' || t.parameter_type || ', elsewhere ' || MIN(o.parameter_type) AS detail
  FROM graphitron_call_context_key_type t
  JOIN graphitron_call_context_key k
    ON k.graph_name = t.graph_name AND k.coordinate = t.coordinate
   AND k.directive_name = t.directive_name AND k.ordinal = t.ordinal AND k.owner = t.owner
   AND k.parameter_name = t.parameter_name AND k.origin_line = t.origin_line
   AND k.origin_column = t.origin_column AND k.origin_position = t.origin_position
  JOIN graphitron_call_context_key ko
    ON ko.graph_name = k.graph_name AND ko.context_key = k.context_key
  JOIN graphitron_call_context_key_type o
    ON o.graph_name = ko.graph_name AND o.coordinate = ko.coordinate
   AND o.directive_name = ko.directive_name AND o.ordinal = ko.ordinal AND o.owner = ko.owner
   AND o.parameter_name = ko.parameter_name AND o.origin_line = ko.origin_line
   AND o.origin_column = ko.origin_column AND o.origin_position = ko.origin_position
   AND o.parameter_type <> t.parameter_type
 WHERE t.graph_name = ?1 AND (k.origin = 'PAIR')
 GROUP BY k.graph_name, k.source_name, k.origin_line, k.origin_column, k.origin_position,
          k.context_key, t.parameter_type
