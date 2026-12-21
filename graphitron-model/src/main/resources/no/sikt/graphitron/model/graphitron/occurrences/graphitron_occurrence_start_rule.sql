-- Occurrence start rule: the rows the occurrences stage writes into graphitron_occurrence at depth 0,
-- the depth binding ?2. For example Film.title on the table-bound Film, and Mutation.createFilm on the
-- root.
-- Where an occurrence chain starts: a field of an object type that is a root, carries @table or is
-- targeted by no output field, a connection type being targeted by the field that returns it, and a
-- field of an interface with a @table of its own. A @table counts as written, whether or not the
-- catalog resolves it (graphitron_table_shaped_type), so the occurrences are a function of the
-- schema alone. A field of a multi-table interface is reached through its participants' own fields,
-- and an input field only under an argument.
SELECT DISTINCT f.graph_name, f.coordinate, f.coordinate AS element_coordinate, f.field_name AS name,
       'FIELD' AS kind, CAST(?2 AS INT) AS depth, f.graph_name AS element_graph_ref,
       f.coordinate AS element_coordinate_ref
  FROM graphitron_field f
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.type_name
 WHERE f.graph_name = ?1
   AND ((t.kind = 'OBJECT'
        AND (EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                      WHERE b.graph_name = t.graph_name AND b.type_name = t.type_name)
             OR (NOT EXISTS (SELECT 1 FROM graphitron_field_target ft
                               JOIN graphitron_type o
                                 ON o.graph_name = ft.graph_name AND o.type_name = ft.type_name
                                AND o.kind IN ('OBJECT', 'INTERFACE')
                              WHERE ft.graph_name = t.graph_name
                                AND ft.target_type_name = t.type_name)
                 AND NOT EXISTS (SELECT 1 FROM graphitron_field_target ft
                                   JOIN graphitron_type o
                                     ON o.graph_name = ft.graph_name AND o.type_name = ft.type_name
                                    AND o.kind IN ('OBJECT', 'INTERFACE')
                                  WHERE ft.graph_name = t.graph_name
                                    AND ft.wrapper_type_name = t.type_name))))
    OR (t.kind = 'INTERFACE'
        AND EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                     WHERE b.graph_name = t.graph_name AND b.type_name = t.type_name)))
