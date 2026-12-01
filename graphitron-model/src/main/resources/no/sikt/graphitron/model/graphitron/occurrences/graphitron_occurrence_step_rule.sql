-- Occurrence step rule: the rows the occurrences stage writes into graphitron_occurrence one step
-- below the occurrences this reading wrote at one depth, the parent's depth binding ?3 and the child's
-- ?4. For example Emne.navn.en under Emne.navn, Query.films(filter:) under Query.films, and
-- Query.films(filter.cast:) under Query.films(filter:).
-- One step down from an occurrence this reading has written: into the fields of the object type with
-- no table a field targets, the connection type for a field returning one rather than the element
-- the target names, onto a field's arguments, and into the fields of the input type an argument
-- or an input field is, spelled inside the argument's parentheses, so Type.field.x is only ever a
-- nested output field. The chain grows only through a nested field, so a target with a table, an
-- interface or a union ends it, its participants' fields starting their own. A step enters no type
-- already on its parent's chain, as graphitron_occurrence_chain states it: the occurrence that would
-- close a cycle keeps its row and grows none.
WITH parent (graph_name, coordinate, element_coordinate, kind, depth) AS (
  SELECT o.graph_name, o.coordinate, o.element_coordinate, o.kind, o.depth
    FROM graphitron_occurrence o
    JOIN store_graph g ON g.graph_name = o.graph_name AND g.last_captured = o.touched_at
   WHERE o.graph_name = ?1 AND o.depth = ?3
)
SELECT p.graph_name, p.coordinate || '.' || c.field_name AS coordinate, c.coordinate AS element_coordinate,
       c.field_name AS name, 'FIELD' AS kind, CAST(?4 AS INT) AS depth, p.graph_name AS element_graph_ref,
       c.coordinate AS element_coordinate_ref, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM parent p
  JOIN graphitron_field f ON f.graph_name = p.graph_name AND f.coordinate = p.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type t
    ON t.graph_name = ft.graph_name
   AND t.type_name = COALESCE(ft.wrapper_type_name, ft.target_type_name) AND t.kind = 'OBJECT'
  JOIN graphitron_field c ON c.graph_name = t.graph_name AND c.type_name = t.type_name
 WHERE p.graph_name = ?1 AND p.kind = 'FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype b
                    WHERE b.graph_name = t.graph_name AND b.type_name = t.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_chain ch
                    WHERE ch.graph_name = p.graph_name AND ch.coordinate = p.coordinate
                      AND ch.type_name = t.type_name)
UNION ALL
SELECT p.graph_name, p.coordinate || '(' || a.argument_name || ':)', a.coordinate, a.argument_name,
       'FIELD_ARGUMENT', CAST(?4 AS INT), p.graph_name, a.coordinate, CAST(?2 AS TIMESTAMP)
  FROM parent p
  JOIN graphitron_field f ON f.graph_name = p.graph_name AND f.coordinate = p.element_coordinate
  JOIN graphitron_argument a
    ON a.graph_name = f.graph_name AND a.type_name = f.type_name AND a.field_name = f.field_name
 WHERE p.graph_name = ?1 AND p.kind = 'FIELD'
UNION ALL
SELECT p.graph_name, LEFT(p.coordinate, CHAR_LENGTH(p.coordinate) - 2) || '.' || c.field_name || ':)',
       c.coordinate, c.field_name, 'INPUT_FIELD', CAST(?4 AS INT), p.graph_name, c.coordinate,
       CAST(?2 AS TIMESTAMP)
  FROM parent p
  JOIN graphitron_argument a ON a.graph_name = p.graph_name AND a.coordinate = p.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = a.graph_name AND t.type_name = a.named_type AND t.kind = 'INPUT_OBJECT'
  JOIN graphitron_field c ON c.graph_name = t.graph_name AND c.type_name = t.type_name
 WHERE p.graph_name = ?1 AND p.kind = 'FIELD_ARGUMENT'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_chain ch
                    WHERE ch.graph_name = p.graph_name AND ch.coordinate = p.coordinate
                      AND ch.type_name = t.type_name)
UNION ALL
SELECT p.graph_name, LEFT(p.coordinate, CHAR_LENGTH(p.coordinate) - 2) || '.' || c.field_name || ':)',
       c.coordinate, c.field_name, 'INPUT_FIELD', CAST(?4 AS INT), p.graph_name, c.coordinate,
       CAST(?2 AS TIMESTAMP)
  FROM parent p
  JOIN graphitron_field f ON f.graph_name = p.graph_name AND f.coordinate = p.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'INPUT_OBJECT'
  JOIN graphitron_field c ON c.graph_name = t.graph_name AND c.type_name = t.type_name
 WHERE p.graph_name = ?1 AND p.kind = 'INPUT_FIELD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_chain ch
                    WHERE ch.graph_name = p.graph_name AND ch.coordinate = p.coordinate
                      AND ch.type_name = t.type_name)
