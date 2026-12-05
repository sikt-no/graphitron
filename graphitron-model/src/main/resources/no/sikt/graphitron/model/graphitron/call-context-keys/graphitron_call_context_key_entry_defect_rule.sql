-- The defects judging the context keys the call-context-keys stage writes into
-- graphitron_call_context_key, at a contextArguments element or at the $context pair's string.
-- A contextArguments element naming a parameter its call is also given a context key for
-- elsewhere, at the element. The detail is the parameter.
SELECT w.graph_name, w.source_name, w.origin_line AS source_line, w.origin_column AS source_column, 'CONTEXT_KEY_DUPLICATE' AS code,
       w.parameter_name AS detail, 'call-context-keys' AS stage
  FROM graphitron_call_context_key w
 WHERE w.graph_name = ?1 AND (w.origin = 'CONTEXT_ARGUMENTS' AND NOT w.written_once)
UNION ALL
-- A contextArguments element whose key fills a parameter of another type elsewhere, at the element,
-- the detail as the pair's: each filling key's type is its graphitron_call_context_key_type row.
SELECT k.graph_name, k.source_name, k.origin_line AS source_line, k.origin_column AS source_column, 'CONTEXT_KEY_TYPE_DISAGREES' AS code,
       k.context_key || ': ' || t.parameter_type || ', elsewhere ' || MIN(o.parameter_type) AS detail,
       'call-context-keys' AS stage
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
 WHERE t.graph_name = ?1 AND (k.origin = 'CONTEXT_ARGUMENTS')
 GROUP BY k.graph_name, k.origin, k.source_name, k.origin_line, k.origin_column,
          k.origin_position, k.context_key, t.parameter_type
UNION ALL
-- Each string one of whose entries the stage refuses, once per code, raised from the entries
-- graphitron_call_context_key_entry_defect_pair_rule states, which the stage stores first.
SELECT DISTINCT d.graph_name, d.source_name, d.source_line, d.source_column, d.code,
       CAST(NULL AS VARCHAR) AS detail, 'call-context-keys' AS stage
  FROM graphitron_argmapping_pair_defect d
 WHERE d.graph_name = ?1 AND d.stage = 'call-context-keys'
