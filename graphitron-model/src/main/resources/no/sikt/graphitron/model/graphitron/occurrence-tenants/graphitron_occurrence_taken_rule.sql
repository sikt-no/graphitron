-- Taken rule: every binder that takes each argument or input-field occurrence, the rows the
-- occurrence-tenants stage writes into graphitron_occurrence_taken after the tenant bindings and slots
-- among the binders. For example Query.films(filter.title:), a column the filter compares, is taken
-- COMPARED, and Query.films(orderBy:) ORDER.
-- The arms of its union are bracketed as a balanced tree, about log2 n deep rather than one level
-- an arm: one UNION takes every way an occurrence is taken, each once, and H2 keeps a parsed copy of a union at every level of its nesting.
(
(
-- A member of the class the occurrence's parent is built into, by the name the class matches on.
SELECT DISTINCT bm.graph_name, bm.coordinate, 'MEMBER' AS taken_by
  FROM graphitron_occurrence_binding_member bm
  JOIN graphitron_occurrence o ON o.graph_name = bm.graph_name AND o.coordinate = bm.coordinate
  JOIN graphitron_occurrence_built_class pr
    ON pr.graph_name = o.graph_name AND pr.coordinate = o.parent_coordinate AND pr.class_name = bm.class_name
 WHERE bm.graph_name = ?1
UNION
(
-- A call's parameter, a condition's, a service's or a write's.
SELECT bp.graph_name, bp.coordinate, 'PARAMETER'
  FROM graphitron_occurrence_binding_parameter bp
 WHERE bp.graph_name = ?1
UNION
-- A routine's parameter its argMapping binds, a child routine's step among them, which runs as a
-- join rather than a call of its own.
SELECT l.graph_name, l.landing_coordinate, 'PARAMETER'
  FROM graphitron_argmapping_landing_occurrence l
 WHERE l.graph_name = ?1 AND l.directive_name = 'routine'
)
)
UNION
(
(
-- A call's tenant, named by the author or read off a record or a node id.
SELECT bt.graph_name, bt.coordinate, 'TENANT'
  FROM graphitron_occurrence_binding_tenant bt
 WHERE bt.graph_name = ?1
UNION
SELECT ts.graph_name, ts.coordinate, 'TENANT'
  FROM graphitron_occurrence_tenant_slot ts
 -- A parent row's slot is read off no argument: its coordinate is the producer's own.
 WHERE ts.graph_name = ?1 AND ts.kind <> 'PARENT_ROW'
)
UNION
(
-- A value bound to the graph's tenant column, which routes the statement to the tenant's database
-- whether or not a predicate compares it, an overriding condition standing in for that predicate. Not
-- a value an update sets the column to: that is the value written, and routes nothing.
SELECT c.graph_name, c.coordinate, 'TENANT'
  FROM graphitron_occurrence_column c
 WHERE c.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_tenant_column tc
                WHERE tc.graph_name = c.graph_name AND tc.source_name = c.table_source_name
                  AND tc.table_schema = c.table_schema AND tc.table_name = c.table_name
                  AND tc.column_name = c.column_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_write_column s
                    WHERE s.graph_name = c.graph_name AND s.input_coordinate = c.coordinate
                      AND s.column_name = c.column_name AND s.role = 'SET')
UNION
-- An @outbox message's key.
SELECT l.graph_name, l.landing_coordinate, 'OUTBOX'
  FROM graphitron_argmapping_landing_occurrence l
 WHERE l.graph_name = ?1 AND l.directive_name = 'outbox'
)
)
)
UNION
(
(
-- Its own @condition.
SELECT o.graph_name, o.coordinate, 'CONDITION'
  FROM graphitron_occurrence o
 WHERE o.graph_name = ?1 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   AND EXISTS (SELECT 1 FROM graphitron_directive_application d
                WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                  AND d.directive_name = 'condition')
UNION
(
-- A filter term, where no overriding condition stands in for the predicate.
SELECT ft.graph_name, ft.coordinate, 'COMPARED'
  FROM graphitron_occurrence_filter_term ft
 WHERE ft.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = ft.graph_name AND ov.coordinate = ft.coordinate)
UNION
-- A column or node id a write or a routine compares: an argument or input field under a field
-- whose statement inserts, updates, deletes or calls a routine, binding a column or a node id, where
-- no overriding condition stands in for it.
SELECT o.graph_name, o.coordinate, 'COMPARED'
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate
   AND p.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE')
 WHERE o.graph_name = ?1 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   AND (EXISTS (SELECT 1 FROM graphitron_occurrence_column c
                 WHERE c.graph_name = o.graph_name AND c.coordinate = o.coordinate)
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                    WHERE n.graph_name = o.graph_name AND n.coordinate = o.coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = o.graph_name AND ov.coordinate = o.coordinate)
)
)
UNION
(
(
-- The argument a node fetcher decodes, as graphitron_occurrence_producer_node states it; another
-- argument of the field is judged as any other.
SELECT pn.graph_name, pn.argument_coordinate, 'NODE'
  FROM graphitron_occurrence_producer_node pn
 WHERE pn.graph_name = ?1
UNION
-- A @lookupKey, which drives its lookup's join whether or not an overriding condition stands in for
-- the field's filter.
SELECT o.graph_name, o.coordinate, 'LOOKUP_KEY'
  FROM graphitron_occurrence o
 WHERE o.graph_name = ?1 AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   AND EXISTS (SELECT 1 FROM graphitron_directive_application d
                WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                  AND d.directive_name = 'lookupKey')
)
UNION
(
-- An @orderBy argument, which graphitron reads itself.
SELECT o.graph_name, o.coordinate, 'ORDER'
  FROM graphitron_occurrence o
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD_ARGUMENT'
   AND EXISTS (SELECT 1 FROM graphitron_directive_application d
                WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                  AND d.directive_name = 'orderBy')
UNION
-- A page argument, which graphitron reads itself: a connection's, on a field @asConnection expands or
-- one returning a connection type its author declared, and a list field's first, which limits the
-- query graphitron writes; a @service hands back its own list, which nothing limits.
SELECT o.graph_name, o.coordinate, 'PAGE'
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence po ON po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
  JOIN graphitron_field f ON f.graph_name = po.graph_name AND f.coordinate = po.element_coordinate
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD_ARGUMENT' AND o.name IN ('first', 'last', 'after', 'before')
   AND (EXISTS (SELECT 1 FROM graphitron_connection_carrier cc
                 WHERE cc.graph_name = f.graph_name AND cc.type_name = f.type_name
                   AND cc.field_name = f.field_name)
        OR EXISTS (SELECT 1 FROM graphitron_connection ce
                    WHERE ce.graph_name = f.graph_name AND ce.type_name = f.named_type)
        OR (o.name = 'first' AND f.is_list
            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer sp
                             WHERE sp.graph_name = po.graph_name AND sp.coordinate = po.coordinate
                               AND sp.kind = 'SERVICE')))
)
)
)
