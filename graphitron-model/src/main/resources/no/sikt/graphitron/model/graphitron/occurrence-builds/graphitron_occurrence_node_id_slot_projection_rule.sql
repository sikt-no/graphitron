-- The key column a written argMapping pair projects out of a node id into the parameter it fills: one
-- row per parameter and node table, in the shape graphitron_occurrence_node_id_slot_projection stores.
-- For example Query.languagesByPrimitive(ref:)'s pair languageId: ref.language_id hands its
-- condition's languageId parameter key position 0 of Language's key, at public.language; a parameter
-- with no row takes the whole key. Read off the slot parameters this stage wrote just before.
SELECT sp.graph_name,
       sp.call_coordinate,
       sp.call,
       sp.position,
       sp.coordinate,
       kc.bound,
       kc.position AS key_position,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_node_id_slot_parameter sp
  JOIN graphitron_occurrence_call_parameter_pair pp
    ON pp.graph_name = sp.graph_name AND pp.coordinate = sp.call_coordinate AND pp.call = sp.call
   AND pp.position = sp.position
  JOIN graphitron_argmapping_landing_key_column kc
    ON kc.graph_name = pp.graph_name AND kc.coordinate = pp.pair_coordinate
   AND kc.directive_name = pp.directive_name AND kc.ordinal = pp.ordinal AND kc.owner = pp.owner
   AND kc.target_name = pp.target_name AND kc.target_kind = pp.target_kind AND kc.call_coordinate = pp.coordinate
   AND kc.landing_coordinate = sp.coordinate
 WHERE sp.graph_name = ?1
