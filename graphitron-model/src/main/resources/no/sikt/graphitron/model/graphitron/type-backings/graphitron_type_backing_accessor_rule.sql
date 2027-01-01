-- One step of the accessor closure, from the backings at the depth ?2 binds to the depth ?3 binds: the
-- types those backings land on, read off or written into a member of the backing class. The stage
-- applies it a depth at a time from the seeds graphitron_type_backing_rule states until a step reaches
-- nothing new, so the closure from the producers' classes is the stored relation itself. A step is
-- taken from a PRODUCER or ACCESSOR row, never a table binding; a pair a producer grounds stays its
-- producer's, and an ACCESSOR row already held at the depth above or nearer is not stated again.
-- Each arm reads a field off a backing's class: where that lands is the member the field names, its
-- own name unless @field overrides it, read off the class for an output type and written into it for
-- an input object, and the class that member delivers. An output field is an edge only where
-- graphitron_field_value_source states it NONE, its value left to whatever holds its parent: a field
-- a producer, an expression or a path supplies is not read off its parent, nor one its table-bound
-- parent's row answers, nor one a producer handing back its own records lifts, even where the
-- record has a member named like it. A field a getter takes the arguments of, as
-- graphitron_field_getter states for the class, lands on what that getter delivers, and not on what a
-- member of the same name taking nothing does. Only object and input object types are landed on. The
-- arms are a UNION, one row however many fields land on one type and class.
SELECT b.graph_name, f.named_type AS type_name, sl.element_class AS class_name,
       'ACCESSOR' AS declared_via, CAST(?3 AS INT) AS depth
  FROM graphitron_field f
  JOIN store_graph_source g ON g.graph_name = f.graph_name
  JOIN code_read_slot sl
    ON sl.source_name = g.source_name AND sl.slot_name = f.bound_name
  -- A class name two of the graph's entries declare is the copy the graph sees, as a classloader
  -- would load it: a slot read off another entry's copy is no edge. The backing names the class
  -- off the visible copy as well as off the slot, the two being equal, since H2 does not carry an
  -- equality across joins: whichever of the slot and the backing the plan reaches first, the copy
  -- is looked up by the classpath's key rather than read off every class the classpath holds.
  JOIN code_classpath_class v
    ON v.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND v.class_name = sl.class_name AND v.source_name = sl.source_name
  JOIN graphitron_type_backing b
    ON b.graph_name = f.graph_name AND b.type_name = f.type_name AND b.class_name = sl.class_name
   AND b.class_name = v.class_name
   AND b.depth = ?2 AND b.declared_via IN ('PRODUCER', 'ACCESSOR')
 WHERE f.graph_name = ?1 AND (sl.element_class IS NOT NULL
   -- The kinds are filters on keys, not joins: H2 searches every join order of a block up to seven
   -- tables, and as joins they would make this block seven.
   AND EXISTS (SELECT 1 FROM graphitron_type owner
                WHERE owner.graph_name = f.graph_name AND owner.type_name = f.type_name
                  AND owner.kind IN ('OBJECT', 'INTERFACE'))
   -- An authored type only: graphitron_type_backing holds a backing of a type an author declared,
   -- and a type macro expansion mints stands on no class.
   AND EXISTS (SELECT 1 FROM graphitron_type child
                WHERE child.graph_name = f.graph_name AND child.type_name = f.named_type
                  AND child.kind IN ('OBJECT', 'INPUT_OBJECT') AND child.origin = 'AUTHORED')
   -- Only a field whose value the schema leaves to whatever holds its parent is read off a member:
   -- not one a producer, an expression or a path supplies, one its table-bound parent's row answers,
   -- or one a producer handing back its own records lifts.
   AND EXISTS (SELECT 1 FROM graphitron_field_value_source vs
                WHERE vs.graph_name = f.graph_name AND vs.type_name = f.type_name
                  AND vs.field_name = f.field_name AND vs.kind = 'NONE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_field_getter fg
                    WHERE fg.graph_name = f.graph_name AND fg.type_name = f.type_name
                      AND fg.field_name = f.field_name AND fg.method_class_name = sl.class_name AND fg.taken)
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing p
                    WHERE p.graph_name = b.graph_name AND p.type_name = f.named_type
                      AND p.class_name = sl.element_class AND p.declared_via = 'PRODUCER')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing held
                    WHERE held.graph_name = b.graph_name AND held.type_name = f.named_type
                      AND held.class_name = sl.element_class AND held.declared_via = 'ACCESSOR'
                      AND held.depth <= ?2))
UNION
SELECT b.graph_name, f.named_type, sl.element_class, 'ACCESSOR', CAST(?3 AS INT)
  FROM graphitron_field f
  JOIN store_graph_source g ON g.graph_name = f.graph_name
  JOIN code_write_slot sl
    ON sl.source_name = g.source_name AND sl.slot_name = f.bound_name
  JOIN code_classpath_class v
    ON v.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND v.class_name = sl.class_name AND v.source_name = sl.source_name
  JOIN graphitron_type_backing b
    ON b.graph_name = f.graph_name AND b.type_name = f.type_name AND b.class_name = sl.class_name
   AND b.class_name = v.class_name
   AND b.depth = ?2 AND b.declared_via IN ('PRODUCER', 'ACCESSOR')
 WHERE f.graph_name = ?1 AND (sl.element_class IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_type owner
                WHERE owner.graph_name = f.graph_name AND owner.type_name = f.type_name
                  AND owner.kind = 'INPUT_OBJECT')
   -- An input object carrying @table is written onto its table's columns, as an output type is
   -- read off them; a table binding holds no input object, so the application says it.
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application x
                    WHERE x.graph_name = f.graph_name AND x.coordinate = f.type_name
                      AND x.directive_name = 'table')
   -- An authored type only: graphitron_type_backing holds a backing of a type an author declared,
   -- and a type macro expansion mints stands on no class.
   AND EXISTS (SELECT 1 FROM graphitron_type child
                WHERE child.graph_name = f.graph_name AND child.type_name = f.named_type
                  AND child.kind IN ('OBJECT', 'INPUT_OBJECT') AND child.origin = 'AUTHORED')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing p
                    WHERE p.graph_name = b.graph_name AND p.type_name = f.named_type
                      AND p.class_name = sl.element_class AND p.declared_via = 'PRODUCER')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing held
                    WHERE held.graph_name = b.graph_name AND held.type_name = f.named_type
                      AND held.class_name = sl.element_class AND held.declared_via = 'ACCESSOR'
                      AND held.depth <= ?2))
UNION
-- A field read by a getter taking its arguments lands on what the getter delivers.
SELECT b.graph_name, f.named_type, m.result_element_class, 'ACCESSOR', CAST(?3 AS INT)
  FROM graphitron_field_getter fg
  JOIN graphitron_type_backing b
    ON b.graph_name = fg.graph_name AND b.type_name = fg.type_name AND b.class_name = fg.method_class_name
   AND b.declared_via = fg.declared_via AND b.depth = ?2
  JOIN graphitron_field f
    ON f.graph_name = fg.graph_name AND f.type_name = fg.type_name AND f.field_name = fg.field_name
  JOIN code_method m
    ON m.source_name = fg.method_source_name AND m.class_name = fg.method_class_name
   AND m.method_name = fg.method_name AND m.descriptor = fg.method_descriptor
 WHERE fg.graph_name = ?1 AND fg.taken AND (m.result_element_class IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_type child
                WHERE child.graph_name = f.graph_name AND child.type_name = f.named_type
                  AND child.kind = 'OBJECT' AND child.origin = 'AUTHORED')
   AND EXISTS (SELECT 1 FROM graphitron_field_value_source vs
                WHERE vs.graph_name = f.graph_name AND vs.type_name = f.type_name
                  AND vs.field_name = f.field_name AND vs.kind = 'NONE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing p
                    WHERE p.graph_name = b.graph_name AND p.type_name = f.named_type
                      AND p.class_name = m.result_element_class AND p.declared_via = 'PRODUCER')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing held
                    WHERE held.graph_name = b.graph_name AND held.type_name = f.named_type
                      AND held.class_name = m.result_element_class AND held.declared_via = 'ACCESSOR'
                      AND held.depth <= ?2))
UNION
-- A list @asConnection pages over: graphitron_field restates it as the connection it mints, and
-- the member still delivers the element the author wrote, which is the type it lands on.
SELECT b.graph_name, c.element_type, sl.element_class, 'ACCESSOR', CAST(?3 AS INT)
  FROM graphitron_connection_carrier c
  JOIN graphitron_field f
    ON f.graph_name = c.graph_name AND f.type_name = c.type_name AND f.field_name = c.field_name
  JOIN store_graph_source g ON g.graph_name = c.graph_name
  JOIN code_read_slot sl
    ON sl.source_name = g.source_name AND sl.slot_name = f.bound_name
  JOIN code_classpath_class v
    ON v.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND v.class_name = sl.class_name AND v.source_name = sl.source_name
  JOIN graphitron_type_backing b
    ON b.graph_name = c.graph_name AND b.type_name = c.type_name AND b.class_name = sl.class_name
   AND b.class_name = v.class_name
   AND b.depth = ?2 AND b.declared_via IN ('PRODUCER', 'ACCESSOR')
 WHERE c.graph_name = ?1 AND (sl.element_class IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_type owner
                WHERE owner.graph_name = c.graph_name AND owner.type_name = c.type_name
                  AND owner.kind IN ('OBJECT', 'INTERFACE'))
   AND EXISTS (SELECT 1 FROM graphitron_type child
                WHERE child.graph_name = c.graph_name AND child.type_name = c.element_type
                  AND child.kind = 'OBJECT' AND child.origin = 'AUTHORED')
   AND EXISTS (SELECT 1 FROM graphitron_field_value_source vs
                WHERE vs.graph_name = c.graph_name AND vs.type_name = c.type_name
                  AND vs.field_name = c.field_name AND vs.kind = 'NONE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing p
                    WHERE p.graph_name = b.graph_name AND p.type_name = c.element_type
                      AND p.class_name = sl.element_class AND p.declared_via = 'PRODUCER')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing held
                    WHERE held.graph_name = b.graph_name AND held.type_name = c.element_type
                      AND held.class_name = sl.element_class AND held.declared_via = 'ACCESSOR'
                      AND held.depth <= ?2))
