-- The column of the parent's row filling each slot a field of the type a @construct builds reads,
-- under each occurrence of the construct field: the pair graphitron_construct_slot pairs with the slot,
-- where it lands on a column under that occurrence, as graphitron_argmapping_landing_column states.
SELECT cs.graph_name,
       lc.call_coordinate,
       cs.element_coordinate,
       cs.position,
       cs.coordinate,
       cs.directive_name,
       cs.ordinal,
       cs.owner,
       cs.target_kind,
       cs.target_name,
       lc.table_source_name,
       lc.table_schema,
       lc.table_name,
       lc.column_name,
       lc.matched_by
  FROM graphitron_construct_slot cs
  JOIN graphitron_argmapping_landing_column lc
    ON lc.graph_name = cs.graph_name AND lc.coordinate = cs.coordinate
   AND lc.directive_name = cs.directive_name AND lc.ordinal = cs.ordinal AND lc.owner = cs.owner
   AND lc.target_kind = cs.target_kind AND lc.target_name = cs.target_name
 WHERE cs.graph_name = ?1
