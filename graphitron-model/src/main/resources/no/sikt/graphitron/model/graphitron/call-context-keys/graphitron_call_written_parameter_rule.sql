-- What an author wrote for each parameter name of a call, under the code reference the call is until
-- its method resolves: an argMapping pair naming it, with the key written for it once where there is
-- one, then a key written for it once that no pair names. A mapping with no code reference, a
-- @routine's, has no call here. A key written twice fills nothing and is no binding here,
-- CONTEXT_KEY_DUPLICATE saying so where each was written.
SELECT w.graph_name,
       w.coordinate,
       w.directive_name,
       w.ordinal,
       w.owner,
       w.target_name AS parameter_name,
       w.bound_to,
       k.context_key
  FROM graphitron_argmapping_pair w
  LEFT JOIN graphitron_call_context_key k
    ON k.graph_name = w.graph_name AND k.coordinate = w.coordinate AND k.directive_name = w.directive_name
   AND k.ordinal = w.ordinal AND k.owner = w.owner AND k.parameter_name = w.target_name AND k.written_once
 WHERE w.graph_name = ?1 AND w.target_kind = 'NAME'
   AND EXISTS (SELECT 1 FROM graphitron_code_reference r
                WHERE r.graph_name = w.graph_name AND r.coordinate = w.coordinate
                  AND r.directive_name = w.directive_name AND r.ordinal = w.ordinal AND r.owner = w.owner)
UNION ALL
SELECT k.graph_name,
       k.coordinate,
       k.directive_name,
       k.ordinal,
       k.owner,
       k.parameter_name,
       CAST(NULL AS VARCHAR),
       k.context_key
  FROM graphitron_call_context_key k
 WHERE k.graph_name = ?1 AND k.written_once
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair w
                    WHERE w.graph_name = k.graph_name AND w.coordinate = k.coordinate
                      AND w.directive_name = k.directive_name AND w.ordinal = k.ordinal AND w.owner = k.owner
                      AND w.target_kind = 'NAME' AND w.target_name = k.parameter_name)
