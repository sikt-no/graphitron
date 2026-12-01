-- The entries under the call-context-keys stage's pair defects, which ArgMappingPairDefects writes
-- under the strings that stage's rule view raises from the same statement.
-- The entries under the call-context-keys stage's pair defects, which ArgMappingPairDefects writes
-- under the strings that stage's rule view raises from the same statement.
WITH
typed_key (graph_name, context_key, parameter_type, origin, source_name, origin_line, origin_column,
           origin_position) AS (
  -- Each key filling a parameter, with the type the parameter is declared as on the method its
  -- call's reference resolved to, as graphitron_call_context_key_entry_defect_rule reads it.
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
)
-- A $context pair naming a parameter its call is also given a context key for elsewhere. The
-- detail is the parameter. The string sits in the file its call's reference does.
SELECT k.graph_name,
       k.source_name,
       k.origin_line AS source_line,
       k.origin_column AS source_column,
       k.origin_position AS position,
       'CONTEXT_KEY_DUPLICATE' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       k.parameter_name AS detail
  FROM graphitron_call_context_key k
 WHERE k.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = k.source_name AND pd.source_line = k.origin_line AND pd.source_column = k.origin_column AND pd.code = 'CONTEXT_KEY_DUPLICATE' AND pd.stage = ?2) AND (k.origin = 'PAIR' AND NOT k.written_once)
UNION ALL
-- A $context pair whose key fills a parameter of another type elsewhere in the graph. The detail is
-- the key, this parameter's type and the least of the others.
SELECT t.graph_name,
       t.source_name,
       t.origin_line AS source_line,
       t.origin_column AS source_column,
       t.origin_position AS position,
       'CONTEXT_KEY_TYPE_DISAGREES' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       t.context_key || ': ' || t.parameter_type || ', elsewhere ' || MIN(o.parameter_type) AS detail
  FROM typed_key t
  JOIN typed_key o
    ON o.graph_name = t.graph_name AND o.context_key = t.context_key
   AND o.parameter_type <> t.parameter_type
 WHERE t.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = t.source_name AND pd.source_line = t.origin_line AND pd.source_column = t.origin_column AND pd.code = 'CONTEXT_KEY_TYPE_DISAGREES' AND pd.stage = ?2) AND (t.origin = 'PAIR')
 GROUP BY t.graph_name, t.source_name, t.origin_line, t.origin_column, t.origin_position,
          t.context_key, t.parameter_type
