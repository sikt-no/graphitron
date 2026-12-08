-- Producer mutation rule: the rows the fetchers stage writes into graphitron_producer_mutation.
-- Each @mutation application written on the field of an insert, an update or a delete producer, by
-- the position its decode is keyed at.
SELECT m.graph_name,
       p.type_name,
       p.field_name,
       m.source_name,
       m.source_line,
       m.source_column
  FROM graphitron_producer p
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = f.graph_name AND da.coordinate = f.coordinate
   AND da.directive_name = 'mutation'
  JOIN graphitron_ast_mutation_entry m
    ON m.graph_name = da.graph_name AND m.source_name = da.source_name
   AND m.source_line = da.source_line AND m.source_column = da.source_column
 WHERE p.graph_name = ?1 AND (p.kind IN ('INSERT', 'UPDATE', 'DELETE'))
