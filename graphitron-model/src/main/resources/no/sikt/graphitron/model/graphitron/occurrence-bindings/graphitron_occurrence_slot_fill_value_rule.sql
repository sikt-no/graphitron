-- A field under a @construct occurrence whose parent is a service's object reads each slot off the
-- accessor landing, under that occurrence, of the pair the construct fills the slot with.
SELECT DISTINCT m.graph_name,
       m.coordinate,
       cs.position,
       'VALUE' AS kind
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence nf ON nf.graph_name = n.graph_name AND nf.coordinate = n.coordinate
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_construct_slot cs
    ON cs.graph_name = m.graph_name AND cs.coordinate = nf.element_coordinate
   AND cs.element_coordinate = m.element_coordinate
  JOIN graphitron_argmapping_landing_accessor la
    ON la.graph_name = cs.graph_name AND la.coordinate = cs.coordinate AND la.directive_name = cs.directive_name
   AND la.ordinal = cs.ordinal AND la.owner = cs.owner AND la.target_kind = cs.target_kind
   AND la.target_name = cs.target_name AND la.call_coordinate = n.coordinate
 WHERE n.graph_name = ?1 AND m.kind = 'FIELD'
