-- The occurrence-bindings stage's defects of a @construct, judged at its field's occurrences.
-- A @construct whose field graphitron cannot fill at every occurrence: its slots are filled from the
-- columns of its parent's row, or from an object a service hands back, read through the accessors its
-- mapping names, and from nothing else, so an occurrence with no row or object, or an object of a
-- class the graph does not know, has nothing to fill from. Not filled yet either: a field reached both
-- under a row and under an object, one fetcher reading the slots from two kinds of parent. A field
-- handed objects of several classes is refused at its type, TYPE_BACKING_CONTESTED, so it is not
-- judged here.
-- Reported at the @construct, once however many such occurrences its field has, the detail what the
-- source is: no row or object, an instance of an unknown class, or a table row beside an instance of
-- the class the object's parent hands back.
-- A construct whose every slot a text fills reads nothing from its parent, so whatever the source it
-- is not judged here.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'CONSTRUCT_SOURCE_UNSUPPORTED' AS code,
       CASE WHEN SUM(CASE WHEN s.kind IS NULL OR s.kind NOT IN ('TABLE', 'OBJECT') THEN 1 ELSE 0 END) > 0
              THEN 'no row or object'
            WHEN SUM(CASE WHEN s.kind = 'OBJECT' AND so.class_name IS NULL THEN 1 ELSE 0 END) > 0
              THEN 'an instance of an unknown class'
            ELSE 'a table row beside an instance of '
                 || MIN(CASE WHEN s.kind = 'OBJECT' THEN so.class_name END) END AS detail,
       'occurrence-bindings' AS stage
  FROM graphitron_directive_application_authored da
  JOIN graphitron_occurrence o
    ON o.graph_name = da.graph_name AND o.element_coordinate = da.coordinate
  LEFT JOIN graphitron_occurrence_source s
    ON s.graph_name = o.graph_name AND s.coordinate = o.coordinate
  LEFT JOIN graphitron_occurrence_source_object so
    ON so.graph_name = s.graph_name AND so.coordinate = s.coordinate
 WHERE da.graph_name = ?1 AND (da.directive_name = 'construct' AND da.source_line IS NOT NULL
   AND NOT (EXISTS (SELECT 1 FROM graphitron_argmapping_pair lp
                     WHERE lp.graph_name = da.graph_name AND lp.coordinate = da.coordinate
                       AND lp.directive_name = da.directive_name AND lp.ordinal = da.ordinal
                       AND lp.context = 'LITERAL')
            AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair pp
                             WHERE pp.graph_name = da.graph_name AND pp.coordinate = da.coordinate
                               AND pp.directive_name = da.directive_name AND pp.ordinal = da.ordinal
                               AND pp.context <> 'LITERAL')))
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
HAVING SUM(CASE WHEN s.kind IS NULL OR s.kind NOT IN ('TABLE', 'OBJECT') THEN 1 ELSE 0 END) > 0
    OR SUM(CASE WHEN s.kind = 'OBJECT' AND so.class_name IS NULL THEN 1 ELSE 0 END) > 0
    OR (SUM(CASE WHEN s.kind = 'TABLE' THEN 1 ELSE 0 END) > 0
        AND SUM(CASE WHEN s.kind = 'OBJECT' THEN 1 ELSE 0 END) > 0)
