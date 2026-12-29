-- Handed order defect rule: the rows the occurrence-orderings stage writes into graphitron_entry_defect.
-- An order written on a list whose rows come in the order a @service handed them back, at the
-- directive: the service sorts what it returns, and graphitron keeps that order, so a written one is
-- never applied. The detail names the directive. A list off the object an @externalField hands over
-- keeps that object's order too and is left alone here: no service is there to sort it.
-- A @defaultOrder on the field; one on a field of the mutation type is DEFAULT_ORDER_ON_MUTATION's.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column, 'ORDER_ON_SERVICE' AS code,
       da.directive_name AS detail, 'occurrence-orderings' AS stage
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate
  JOIN graphitron_occurrence_handed_order h ON h.graph_name = o.graph_name AND h.coordinate = o.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'defaultOrder'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_reader xr
                    WHERE xr.graph_name = o.graph_name AND xr.coordinate = o.parent_coordinate
                      AND xr.reads = 'EXPRESSION')
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                      AND ro.operation = 'MUTATION')
UNION ALL
-- An @orderBy argument on the field, at the argument.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column, 'ORDER_ON_SERVICE',
       da.directive_name, 'occurrence-orderings'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_occurrence a ON a.graph_name = da.graph_name AND a.element_coordinate = da.coordinate
  JOIN graphitron_occurrence_handed_order h
    ON h.graph_name = a.graph_name AND h.coordinate = a.parent_coordinate
  JOIN graphitron_occurrence o ON o.graph_name = h.graph_name AND o.coordinate = h.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'orderBy' AND a.kind = 'FIELD_ARGUMENT'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_reader xr
                    WHERE xr.graph_name = o.graph_name AND xr.coordinate = o.parent_coordinate
                      AND xr.reads = 'EXPRESSION')
