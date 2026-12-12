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
