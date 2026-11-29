-- An @externalField occurrence binds an expression at each table its values are rows of: the table
-- its method takes, the parent's row for a field of a table-bound type and the nesting chain's
-- anchor for a field of a nesting type under one. Which method computes it is the call's, below.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       st.table_schema || '.' || st.table_name AS bound,
       'EXPRESSION' AS kind,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_binding_claim x
    ON x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate AND x.kind = 'EXPRESSION'
  JOIN graphitron_occurrence_source_table st
    ON st.graph_name = o.graph_name AND st.coordinate = o.coordinate
 WHERE o.graph_name = ?1 AND (o.kind = 'FIELD')
