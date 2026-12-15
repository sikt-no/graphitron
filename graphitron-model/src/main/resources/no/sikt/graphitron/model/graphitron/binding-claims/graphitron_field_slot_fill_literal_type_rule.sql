-- The LITERAL fills of graphitron_field_slot_fill_type: each slot of the type a @construct builds that
-- a text in its mapping fills, as graphitron_construct_slot pairs them, filled with a java.lang.String
-- whatever parent the construct is read under. A definition fact, so stated once per construct field.
SELECT cs.graph_name, cs.coordinate, cs.element_coordinate, cs.position,
       'java.lang.String' AS value_type, 'LITERAL' AS kind
  FROM graphitron_construct_slot cs
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = cs.graph_name AND p.coordinate = cs.coordinate
   AND p.directive_name = cs.directive_name AND p.ordinal = cs.ordinal AND p.owner = cs.owner
   AND p.target_kind = cs.target_kind AND p.target_name = cs.target_name
 WHERE cs.graph_name = ?1 AND (p.context = 'LITERAL')
