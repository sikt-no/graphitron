-- The defects judging the context keys the call-context-keys stage writes into
-- graphitron_call_context_key, at a contextArguments element or at the $context pair's string.
WITH
typed_key (graph_name, context_key, parameter_type, origin, source_name, origin_line, origin_column,
           origin_position) AS (
  -- Each key filling a parameter, with the type the parameter is declared as on the method its
  -- call's reference resolved to. Silent where the reference resolved to no single method or the
  -- method was compiled without parameter names, which the reference's own defects and
  -- PARAMETER_NAMES_MISSING report, and on a parameter written twice, which fills nothing.
  SELECT k.graph_name, k.context_key, cp.parameter_type, k.origin, k.source_name, k.origin_line,
         k.origin_column, k.origin_position
    FROM graphitron_call_context_key k
    JOIN graphitron_code_reference r
      ON r.graph_name = k.graph_name AND r.coordinate = k.coordinate
     AND r.directive_name = k.directive_name AND r.ordinal = k.ordinal AND r.owner = k.owner
     AND r.method_descriptor IS NOT NULL
    JOIN code_method_parameter cp
      ON cp.source_name = r.method_source_name AND cp.class_name = r.method_class_name
     AND cp.method_name = r.method_name AND cp.descriptor = r.method_descriptor
     AND cp.parameter_name = k.parameter_name
   WHERE k.graph_name = ?1 AND (k.written_once)
),
type_disagreement (graph_name, origin, source_name, origin_line, origin_column, origin_position,
                   detail) AS (
  -- A key filling a parameter of one type here and of another elsewhere in the graph: the request
  -- context carries one value under a key, which the generated code reads as one class. The detail
  -- is the key, this parameter's type, and the least of the other types it fills, so a key filling
  -- three types still names one per site, the same one each reading.
  SELECT t.graph_name, t.origin, t.source_name, t.origin_line, t.origin_column, t.origin_position,
         t.context_key || ': ' || t.parameter_type || ', elsewhere ' || MIN(o.parameter_type)
    FROM typed_key t
    JOIN typed_key o
      ON o.graph_name = t.graph_name AND o.context_key = t.context_key
     AND o.parameter_type <> t.parameter_type
 WHERE t.graph_name = ?1
 GROUP BY t.graph_name, t.origin, t.source_name, t.origin_line, t.origin_column,
            t.origin_position, t.context_key, t.parameter_type
),
pair_defect (graph_name, source_name, source_line, source_column, position, code, detail) AS (
  -- A $context pair naming a parameter its call is also given a context key for elsewhere. The
  -- detail is the parameter. The string sits in the file its call's reference does.
  SELECT k.graph_name, k.source_name, k.origin_line, k.origin_column, k.origin_position,
         'CONTEXT_KEY_DUPLICATE', k.parameter_name
    FROM graphitron_call_context_key k
   WHERE k.graph_name = ?1 AND (k.origin = 'PAIR' AND NOT k.written_once)
  UNION ALL
  -- A $context pair whose key fills a parameter of another type elsewhere.
  SELECT d.graph_name, d.source_name, d.origin_line, d.origin_column, d.origin_position,
         'CONTEXT_KEY_TYPE_DISAGREES', d.detail
    FROM type_disagreement d
   WHERE d.graph_name = ?1 AND (d.origin = 'PAIR')
)
-- A contextArguments element naming a parameter its call is also given a context key for
-- elsewhere, at the element. The detail is the parameter.
SELECT w.graph_name, w.source_name, w.origin_line AS source_line, w.origin_column AS source_column, 'CONTEXT_KEY_DUPLICATE' AS code,
       w.parameter_name AS detail, 'call-context-keys' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_call_context_key w
 WHERE w.graph_name = ?1 AND (w.origin = 'CONTEXT_ARGUMENTS' AND NOT w.written_once)
UNION ALL
-- A contextArguments element whose key fills a parameter of another type elsewhere, at the element.
SELECT d.graph_name, d.source_name, d.origin_line AS source_line, d.origin_column AS source_column, 'CONTEXT_KEY_TYPE_DISAGREES' AS code,
       d.detail, 'call-context-keys' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM type_disagreement d
 WHERE d.graph_name = ?1 AND (d.origin = 'CONTEXT_ARGUMENTS')
UNION ALL
-- Each string one of whose entries a rule above refuses, once per code; the entries are
-- graphitron_call_context_key_entry_defect_pair_rule's rows, written under it.
SELECT DISTINCT d.graph_name, d.source_name, d.source_line, d.source_column, d.code,
       CAST(NULL AS VARCHAR) AS detail, 'call-context-keys' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM pair_defect d
 WHERE d.graph_name = ?1
