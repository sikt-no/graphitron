-- One step of the accessor closure: the types the backings this reading has reached land on, read off
-- or written into a member of the backing class. The stage applies it again until a step reaches
-- nothing new, so the closure from the producers' classes is the stored relation itself; reached is a
-- PRODUCER or ACCESSOR row, never a table binding, and a pair a producer grounds stays its producer's.
-- reached_touched_at is the reading that marked the backing stepped from, which the stage filters to
-- its own, so a backing the last reading left is never stepped from.
-- One step of the accessor closure: the types the backings this reading has reached land on, read off
-- or written into a member of the backing class. The stage applies it again until a step reaches
-- nothing new, so the closure from the producers' classes is the stored relation itself; reached is a
-- PRODUCER or ACCESSOR row, never a table binding, and a pair a producer grounds stays its producer's.
-- reached_touched_at is the reading that marked the backing stepped from, which the stage filters to
-- its own, so a backing the last reading left is never stepped from.
WITH -- Where reading a field off a class lands: the member the field names, its own name unless @field
-- overrides it, read off the class for an output type and written into it for an input object, and
-- the class that member delivers. A field a producer directive supplies is not read off its parent,
-- so it is no edge, and only object and input object types are landed on.
hop (graph_name, type_name, from_class, to_type, to_class) AS (
  SELECT f.graph_name, f.type_name, sl.class_name, f.named_type, sl.element_class
    FROM graphitron_field f
    JOIN store_graph_source g ON g.graph_name = f.graph_name
    JOIN code_read_slot sl
      ON sl.source_name = g.source_name AND sl.slot_name = f.bound_name
    -- A class name two of the graph's entries declare is the copy the graph sees, as a classloader
    -- would load it: a slot read off another entry's copy is no edge.
    JOIN code_graph_class v
      ON v.graph_name = g.graph_name AND v.class_name = sl.class_name AND v.source_name = sl.source_name
   WHERE f.graph_name = ?1 AND (sl.element_class IS NOT NULL
     -- The kinds are filters on keys, not joins: H2 searches every join order of a block up to seven
     -- tables, and as joins they made this block seven, which cost a tenth of a second to plan.
     AND EXISTS (SELECT 1 FROM graphitron_type owner
                  WHERE owner.graph_name = f.graph_name AND owner.type_name = f.type_name
                    AND owner.kind IN ('OBJECT', 'INTERFACE'))
     -- An authored type only: graphitron_type_backing holds a backing of a type an author declared,
     -- and a type macro expansion mints stands on no class.
     AND EXISTS (SELECT 1 FROM graphitron_type child
                  WHERE child.graph_name = f.graph_name AND child.type_name = f.named_type
                    AND child.kind IN ('OBJECT', 'INPUT_OBJECT') AND child.origin = 'AUTHORED')
     -- Read off the stored applications rather than the reference sites: H2 evaluates a view
     -- again for every hop row, and on a consumer schema that was most of the rule's time.
     AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application x
                      WHERE x.graph_name = f.graph_name
                        AND x.coordinate = f.type_name || '.' || f.field_name
                        AND x.directive_name IN ('service', 'externalField')))
  UNION ALL
  SELECT f.graph_name, f.type_name, sl.class_name, f.named_type, sl.element_class
    FROM graphitron_field f
    JOIN store_graph_source g ON g.graph_name = f.graph_name
    JOIN code_write_slot sl
      ON sl.source_name = g.source_name AND sl.slot_name = f.bound_name
    JOIN code_graph_class v
      ON v.graph_name = g.graph_name AND v.class_name = sl.class_name AND v.source_name = sl.source_name
   WHERE f.graph_name = ?1 AND (sl.element_class IS NOT NULL
     AND EXISTS (SELECT 1 FROM graphitron_type owner
                  WHERE owner.graph_name = f.graph_name AND owner.type_name = f.type_name
                    AND owner.kind = 'INPUT_OBJECT')
     -- An authored type only: graphitron_type_backing holds a backing of a type an author declared,
     -- and a type macro expansion mints stands on no class.
     AND EXISTS (SELECT 1 FROM graphitron_type child
                  WHERE child.graph_name = f.graph_name AND child.type_name = f.named_type
                    AND child.kind IN ('OBJECT', 'INPUT_OBJECT') AND child.origin = 'AUTHORED'))
  UNION ALL
  -- A list @asConnection pages over: graphitron_field restates it as the connection it mints, and
  -- the member still delivers the element the author wrote, which is the type it lands on.
  SELECT c.graph_name, c.type_name, sl.class_name, c.element_type, sl.element_class
    FROM graphitron_connection_carrier c
    JOIN graphitron_field f
      ON f.graph_name = c.graph_name AND f.type_name = c.type_name AND f.field_name = c.field_name
    JOIN store_graph_source g ON g.graph_name = c.graph_name
    JOIN code_read_slot sl
      ON sl.source_name = g.source_name AND sl.slot_name = f.bound_name
    JOIN code_graph_class v
      ON v.graph_name = g.graph_name AND v.class_name = sl.class_name AND v.source_name = sl.source_name
   WHERE c.graph_name = ?1 AND (sl.element_class IS NOT NULL
     AND EXISTS (SELECT 1 FROM graphitron_type owner
                  WHERE owner.graph_name = c.graph_name AND owner.type_name = c.type_name
                    AND owner.kind IN ('OBJECT', 'INTERFACE'))
     AND EXISTS (SELECT 1 FROM graphitron_type child
                  WHERE child.graph_name = c.graph_name AND child.type_name = c.element_type
                    AND child.kind = 'OBJECT' AND child.origin = 'AUTHORED')
     AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application x
                      WHERE x.graph_name = c.graph_name AND x.coordinate = c.coordinate
                        AND x.directive_name IN ('service', 'externalField')))
)
SELECT DISTINCT b.graph_name,
       h.to_type AS type_name,
       h.to_class AS class_name,
       'ACCESSOR' AS declared_via, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_type_backing b
  JOIN hop h
    ON h.graph_name = b.graph_name AND h.type_name = b.type_name AND h.from_class = b.class_name
 WHERE b.graph_name = ?1 AND b.touched_at = ?2 AND (b.declared_via IN ('PRODUCER', 'ACCESSOR')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing p
                    WHERE p.graph_name = b.graph_name AND p.type_name = h.to_type
                      AND p.class_name = h.to_class AND p.declared_via = 'PRODUCER'
                      AND p.touched_at = b.touched_at))
