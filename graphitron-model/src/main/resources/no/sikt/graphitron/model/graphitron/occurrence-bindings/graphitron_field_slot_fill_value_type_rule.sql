-- The VALUE fills of graphitron_field_slot_fill_type: each Java type a nesting field fills a slot of
-- the type it returns with, under any of its nesting occurrences, from the accessor chain off the
-- object a service handed back, the accessor landing of the @construct pair filling the slot, typed by
-- what the chain's last member declares, a primitive boxed, so an int accessor and an INTEGER column
-- agree. One row per type, however many occurrences give it.
SELECT DISTINCT n.graph_name, no.element_coordinate AS coordinate, m.element_coordinate, fv.position,
       COALESCE(b.boxed, la.declared_type) AS value_type, 'VALUE' AS kind
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence no ON no.graph_name = n.graph_name AND no.coordinate = n.coordinate
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_occurrence_slot_fill fv
    ON fv.graph_name = m.graph_name AND fv.coordinate = m.coordinate AND fv.kind = 'VALUE'
  JOIN graphitron_construct_slot cs
    ON cs.graph_name = m.graph_name AND cs.coordinate = no.element_coordinate
   AND cs.element_coordinate = m.element_coordinate AND cs.position = fv.position
  JOIN graphitron_argmapping_landing_accessor la
    ON la.graph_name = cs.graph_name AND la.coordinate = cs.coordinate AND la.directive_name = cs.directive_name
   AND la.ordinal = cs.ordinal AND la.owner = cs.owner AND la.target_kind = cs.target_kind
   AND la.target_name = cs.target_name AND la.call_coordinate = n.coordinate
  LEFT JOIN (VALUES ('boolean', 'java.lang.Boolean'), ('byte', 'java.lang.Byte'),
                    ('char', 'java.lang.Character'), ('short', 'java.lang.Short'),
                    ('int', 'java.lang.Integer'), ('long', 'java.lang.Long'),
                    ('float', 'java.lang.Float'), ('double', 'java.lang.Double')) b (prim, boxed)
    ON b.prim = la.declared_type
 WHERE n.graph_name = ?1
