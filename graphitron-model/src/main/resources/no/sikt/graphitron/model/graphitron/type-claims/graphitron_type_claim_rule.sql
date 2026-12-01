-- What each type's written directives claim it stands for: rows of a table from @table, an error
-- its handlers fill from an exception from @error, a scalar bound to a constant from @scalarType and
-- a scalar Graphitron generates from @generatedScalar. A claim is what was written, whether or not it
-- resolves. None of the four repeats, so a type's one application of each is its ordinal 0,
-- whether written on its declaration or an extension; a refused schema repeating one still claims
-- once.
-- What each type's written directives claim it stands for: rows of a table from @table, an error
-- its handlers fill from an exception from @error, a scalar bound to a constant from @scalarType and
-- a scalar Graphitron generates from @generatedScalar. A claim is what was written, whether or not it
-- resolves. None of the four repeats, so a type's one application of each is its ordinal 0,
-- whether written on its declaration or an extension; a refused schema repeating one still claims
-- once.
SELECT e.graph_name,
       e.coordinate,
       CASE da.directive_name WHEN 'table' THEN 'TABLE_TYPE' WHEN 'error' THEN 'ERROR_TYPE'
                              WHEN 'scalarType' THEN 'SCALAR_TYPE' ELSE 'GENERATED_SCALAR' END AS kind,
       e.coordinate AS claimer,
       CAST(0 AS INTEGER) AS priority,
       'type-claims' AS stage,
       da.source_name,
       da.source_line,
       da.source_column,
       e.graph_name AS element_graph_ref,
       e.coordinate AS element_coordinate_ref, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_element e
  JOIN graphitron_directive_application da
    ON da.graph_name = e.graph_name AND da.coordinate = e.coordinate
   AND da.directive_name IN ('table', 'error', 'scalarType', 'generatedScalar') AND da.ordinal = 0
 WHERE e.graph_name = ?1 AND (e.element_kind = 'NAMED_TYPE')
