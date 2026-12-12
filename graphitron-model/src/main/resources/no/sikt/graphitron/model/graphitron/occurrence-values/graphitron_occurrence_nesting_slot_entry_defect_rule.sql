-- The occurrence-values stage's defects of the values filling a nesting type's slots, once both a
-- column's fill and an accessor's are stated.
-- A slot of one nesting type its fills give values of more than one Java type: the fields of a nesting
-- type have one fetcher each, which reads the slot as one type whatever parent fills it, so every fill
-- of a slot must agree. A fill is a column field's column read off its nesting occurrence's parent
-- row, under a @construct the column its mapping names, and its type the Java type the column binds
-- to, after any converter, which is what the fetcher reads. Reported at each nesting field filling
-- the slot with a type another fill disagrees with, so the report does not depend on an order, the
-- detail the slot and the type that field fills it with, the least where it fills several such.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'NESTING_SLOT_TYPES_DIFFER' AS code, MIN(d.slot || ': ' || d.java_type) AS detail,
       'occurrence-values' AS stage
  FROM (SELECT n.graph_name, n.coordinate AS nesting_coordinate, n.target_type, s.spelling AS slot,
               sc.binding_type AS java_type
          FROM graphitron_occurrence_nesting n
          JOIN graphitron_occurrence m ON m.graph_name = n.graph_name AND m.parent_coordinate = n.coordinate
          JOIN graphitron_element_slot s
            ON s.graph_name = m.graph_name AND s.coordinate = m.element_coordinate AND s.position = 0
          JOIN graphitron_occurrence_column oc ON oc.graph_name = m.graph_name AND oc.coordinate = m.coordinate
          JOIN sql_column sc
            ON sc.source_name = oc.table_source_name AND sc.table_schema = oc.table_schema
           AND sc.table_name = oc.table_name AND sc.column_name = oc.column_name
         WHERE n.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_join_path_step ps
                                                   WHERE ps.graph_name = m.graph_name
                                                     AND ps.coordinate = m.coordinate))) d
  JOIN graphitron_occurrence no ON no.graph_name = d.graph_name AND no.coordinate = d.nesting_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = no.graph_name AND el.coordinate = no.element_coordinate
 WHERE d.graph_name = ?1 AND (EXISTS (
         SELECT 1
           FROM graphitron_occurrence_nesting n2
           JOIN graphitron_occurrence m2 ON m2.graph_name = n2.graph_name AND m2.parent_coordinate = n2.coordinate
           JOIN graphitron_element_slot s2
             ON s2.graph_name = m2.graph_name AND s2.coordinate = m2.element_coordinate AND s2.position = 0
           JOIN graphitron_occurrence_column oc2 ON oc2.graph_name = m2.graph_name AND oc2.coordinate = m2.coordinate
           JOIN sql_column sc2
             ON sc2.source_name = oc2.table_source_name AND sc2.table_schema = oc2.table_schema
            AND sc2.table_name = oc2.table_name AND sc2.column_name = oc2.column_name
          WHERE n2.graph_name = d.graph_name AND n2.target_type = d.target_type AND s2.spelling = d.slot
            AND sc2.binding_type <> d.java_type
            AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step ps2
                             WHERE ps2.graph_name = m2.graph_name AND ps2.coordinate = m2.coordinate)))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
