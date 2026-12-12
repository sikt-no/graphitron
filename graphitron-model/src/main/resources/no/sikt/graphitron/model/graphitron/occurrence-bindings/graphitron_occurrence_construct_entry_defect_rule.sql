-- The occurrence-bindings stage's defects of a @construct, judged at its field's occurrences.
-- A @construct whose field has an occurrence: graphitron does not generate the object a construct
-- builds yet, and the generator stops on the stored refusal before it reads the shape. Reported at
-- the @construct, once however many occurrences its field has, with no detail.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'CONSTRUCT_EMISSION_DEFERRED' AS code, CAST(NULL AS VARCHAR) AS detail,
       'occurrence-bindings' AS stage
  FROM graphitron_directive_application_authored da
 WHERE da.graph_name = ?1 AND (da.directive_name = 'construct' AND da.source_line IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_occurrence o
                WHERE o.graph_name = da.graph_name AND o.element_coordinate = da.coordinate))
UNION ALL
-- A @construct an occurrence of whose field reads no table row: graphitron fills a construct's slots
-- from the columns of its parent's row, and from an object a service hands back, read through its
-- accessors, not yet; no other source is a construct's. Reported at the @construct, once however
-- many such occurrences its field has, the detail what the source is: an instance of the class the
-- parent hands back, or no row or object where the occurrence has no source.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'CONSTRUCT_SOURCE_UNSUPPORTED',
       MIN(CASE WHEN s.kind = 'OBJECT' THEN 'an instance of ' || COALESCE(so.class_name, 'an unknown class')
                ELSE 'no row or object' END),
       'occurrence-bindings'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_occurrence o
    ON o.graph_name = da.graph_name AND o.element_coordinate = da.coordinate
  LEFT JOIN graphitron_occurrence_source s
    ON s.graph_name = o.graph_name AND s.coordinate = o.coordinate
  LEFT JOIN graphitron_occurrence_source_object so
    ON so.graph_name = s.graph_name AND so.coordinate = s.coordinate
 WHERE da.graph_name = ?1 AND (da.directive_name = 'construct' AND da.source_line IS NOT NULL
   AND (s.kind IS NULL OR s.kind <> 'TABLE'))
 GROUP BY da.graph_name, da.source_name, da.source_line, da.source_column
