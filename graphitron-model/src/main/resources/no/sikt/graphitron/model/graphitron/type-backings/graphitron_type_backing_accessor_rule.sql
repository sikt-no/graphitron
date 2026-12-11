-- One step of the accessor closure, from the backings at the depth ?2 binds to the depth ?3 binds: the
-- types those backings land on, read off or written into a member of the backing class. The stage
-- applies it a depth at a time from the seeds graphitron_type_backing_rule states until a step reaches
-- nothing new, so the closure from the producers' classes is the stored relation itself. A step is
-- taken from a PRODUCER or ACCESSOR row, never a table binding; a pair a producer grounds stays its
-- producer's, and an ACCESSOR row already held at the depth above or nearer is not stated again.
-- Each arm reads a field off a backing's class: where that lands is the member the field names, its
-- own name unless @field overrides it, read off the class for an output type and written into it for
-- an input object, and the class that member delivers. A field a producer directive supplies is not
-- read off its parent, so it is no edge; nor is a field of a type carrying @table, which its table
-- answers whatever class the type is handed back as, a key the lift reads on from. Only object and
-- input object types are landed on. The arms are a UNION, one row however many fields land on one
-- type and class.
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
   -- A table-bound type's fields are read off its table, by its columns and its paths, whatever
   -- class a producer hands it back as, so no field of it is read through a member of that class.
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype pt
                    WHERE pt.graph_name = f.graph_name AND pt.type_name = f.type_name)
   -- Read off the stored applications rather than the reference sites: H2 evaluates a view
   -- again for every row, and on a consumer schema that was most of the rule's time.
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application x
                    WHERE x.graph_name = f.graph_name
                      AND x.coordinate = f.type_name || '.' || f.field_name
                      AND x.directive_name IN ('service', 'externalField'))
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
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype pt
                    WHERE pt.graph_name = c.graph_name AND pt.type_name = c.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application x
                    WHERE x.graph_name = c.graph_name AND x.coordinate = c.coordinate
                      AND x.directive_name IN ('service', 'externalField'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing p
                    WHERE p.graph_name = b.graph_name AND p.type_name = c.element_type
                      AND p.class_name = sl.element_class AND p.declared_via = 'PRODUCER')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_backing held
                    WHERE held.graph_name = b.graph_name AND held.type_name = c.element_type
                      AND held.class_name = sl.element_class AND held.declared_via = 'ACCESSOR'
                      AND held.depth <= ?2))
