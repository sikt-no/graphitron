-- What each field carrying a @construct builds its record from. CONSTANT where every pair of its
-- mapping is a text, so it reads nothing of its parent: a slot no pair names is filled from nothing,
-- which PARAMETER_UNFILLED judges, not from the parent. Else OBJECT where every occurrence sits under
-- an object a service hands back of a class the graph knows, all of one class; else ROW where every
-- occurrence reads a table row. Any other field has no row, and that absence is the refusal:
-- CONSTRUCT_SOURCE_UNSUPPORTED reads it, and a field handed objects of several classes is refused at
-- its type, TYPE_BACKING_CONTESTED.
SELECT x.graph_name,
       x.coordinate,
       CASE WHEN x.texts_only THEN 'CONSTANT'
            WHEN x.occurrences > 0 AND x.under_objects = x.occurrences AND x.classes = 1 THEN 'OBJECT'
            ELSE 'ROW' END AS parent_kind,
       CASE WHEN NOT x.texts_only AND x.occurrences > 0 AND x.under_objects = x.occurrences
                 AND x.classes = 1
            THEN x.some_class END AS parent_class
  FROM (SELECT f.graph_name,
               f.coordinate,
               (EXISTS (SELECT 1 FROM graphitron_argmapping_pair lp
                         WHERE lp.graph_name = f.graph_name AND lp.coordinate = f.coordinate
                           AND lp.directive_name = 'construct' AND lp.context = 'LITERAL')
                AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pp
                                 WHERE pp.graph_name = f.graph_name AND pp.coordinate = f.coordinate
                                   AND pp.directive_name = 'construct' AND pp.context <> 'LITERAL'))
                 AS texts_only,
               (SELECT COUNT(*) FROM graphitron_occurrence o
                 WHERE o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate) AS occurrences,
               (SELECT COUNT(*) FROM graphitron_occurrence o
                  JOIN graphitron_occurrence_source s
                    ON s.graph_name = o.graph_name AND s.coordinate = o.coordinate AND s.kind = 'TABLE'
                 WHERE o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate) AS under_rows,
               (SELECT COUNT(*) FROM graphitron_occurrence o
                  JOIN graphitron_occurrence_source s
                    ON s.graph_name = o.graph_name AND s.coordinate = o.coordinate AND s.kind = 'OBJECT'
                  JOIN graphitron_occurrence_source_object so
                    ON so.graph_name = s.graph_name AND so.coordinate = s.coordinate
                 WHERE o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate) AS under_objects,
               (SELECT COUNT(DISTINCT so.class_name) FROM graphitron_occurrence o
                  JOIN graphitron_occurrence_source_object so
                    ON so.graph_name = o.graph_name AND so.coordinate = o.coordinate
                 WHERE o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate) AS classes,
               (SELECT MIN(so.class_name) FROM graphitron_occurrence o
                  JOIN graphitron_occurrence_source_object so
                    ON so.graph_name = o.graph_name AND so.coordinate = o.coordinate
                 WHERE o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate) AS some_class
          FROM graphitron_field f
         WHERE f.graph_name = ?1
           AND EXISTS (SELECT 1 FROM graphitron_binding_claim bc
                        WHERE bc.graph_name = f.graph_name AND bc.coordinate = f.coordinate
                          AND bc.kind = 'CONSTRUCT')) x
 WHERE x.texts_only
    OR (x.occurrences > 0 AND x.under_objects = x.occurrences AND x.classes = 1)
    OR x.under_rows = x.occurrences
