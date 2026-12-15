-- The occurrence-values stage's defects of the values filling a nesting type's slots, once both a
-- column's fill and an accessor's are stated.
-- A slot of one nesting type its fills give values of more than one Java type: the fields of a nesting
-- type have one fetcher each, which reads the slot as one type whatever parent fills it, so every fill
-- of a slot must agree. A fill is what graphitron_field_slot_fill_type states for a field filling the
-- slot: under a nesting occurrence of a nesting field a column field's column or a foreign node id
-- field's key column read off the parent row, under a @construct the column its mapping names, typed by
-- the Java type the column binds to, after any converter, which is what the fetcher reads; and a text a
-- @construct writes, a java.lang.String. Reported at each field filling the slot with a type another
-- fill disagrees with, so the report does not depend on an order, the detail the slot and the type that
-- field fills it with, the least where it fills several such.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'NESTING_SLOT_TYPES_DIFFER' AS code, MIN(d.slot || ': ' || d.value_type) AS detail,
       'occurrence-values' AS stage
  FROM (SELECT ft.graph_name, ft.coordinate, f.type_name, s.spelling AS slot, ft.value_type
          FROM graphitron_field_slot_fill_type ft
          JOIN graphitron_field f ON f.graph_name = ft.graph_name AND f.coordinate = ft.element_coordinate
          JOIN graphitron_element_slot s
            ON s.graph_name = ft.graph_name AND s.coordinate = ft.element_coordinate AND s.position = ft.position
         WHERE ft.graph_name = ?1) d
  JOIN (SELECT f.type_name, s.spelling AS slot
          FROM graphitron_field_slot_fill_type ft
          JOIN graphitron_field f ON f.graph_name = ft.graph_name AND f.coordinate = ft.element_coordinate
          JOIN graphitron_element_slot s
            ON s.graph_name = ft.graph_name AND s.coordinate = ft.element_coordinate AND s.position = ft.position
         WHERE ft.graph_name = ?1
         GROUP BY f.type_name, s.spelling
        HAVING COUNT(DISTINCT ft.value_type) > 1) x
    ON x.type_name = d.type_name AND x.slot = d.slot
  JOIN graphql_ast_element_entry el ON el.graph_name = d.graph_name AND el.coordinate = d.coordinate
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
