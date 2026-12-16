-- The VALUE fills of graphitron_field_slot_fill_type: each Java type a nesting field fills a slot of
-- the type it returns with, under any of its nesting occurrences, from the accessor chain off the
-- object a service handed back graphitron_occurrence_slot_fill_value states, typed by what the chain's
-- last member declares, a primitive boxed, so an int accessor and an INTEGER column agree. One row per
-- type, however many occurrences give it, and none where a column fill of the field, under another of
-- its occurrences, already states the type: a field reached under both a row and an object is one
-- fact per type, and the COLUMN rows, stated first by the same writer, carry it.
SELECT DISTINCT n.graph_name, no.element_coordinate AS coordinate, m.element_coordinate, fv.position,
       COALESCE(b.boxed, fv.declared_type) AS value_type, 'VALUE' AS kind
  FROM graphitron_occurrence_nesting n
  JOIN graphitron_occurrence no ON no.graph_name = n.graph_name AND no.coordinate = n.coordinate
  JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
  JOIN graphitron_occurrence_slot_fill_value fv
    ON fv.graph_name = m.graph_name AND fv.coordinate = m.coordinate
  LEFT JOIN (VALUES ('boolean', 'java.lang.Boolean'), ('byte', 'java.lang.Byte'),
                    ('char', 'java.lang.Character'), ('short', 'java.lang.Short'),
                    ('int', 'java.lang.Integer'), ('long', 'java.lang.Long'),
                    ('float', 'java.lang.Float'), ('double', 'java.lang.Double')) b (prim, boxed)
    ON b.prim = fv.declared_type
 WHERE n.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_field_slot_fill_type ct
                    WHERE ct.graph_name = n.graph_name AND ct.coordinate = no.element_coordinate
                      AND ct.element_coordinate = m.element_coordinate AND ct.position = fv.position
                      AND ct.value_type = COALESCE(b.boxed, fv.declared_type) AND ct.kind = 'COLUMN')
