-- Order default defect rule: the rows the occurrence-orderings stage writes into graphitron_entry_defect
-- for a default an ordering writes beside the one the list has. A list read when the client gives no
-- order is read in one order, its @defaultOrder or its table's primary key, and the order model
-- states that one; a second default written elsewhere has no place in it. Raised beside the stage's
-- ordering defect rule rather than as arms of it, so neither rule nests a union deeper than seven.
-- A default written on an order input's sort field: a value of the input naming no choice would pick
-- the one written there, a default beside the list's own that the order model has no place for.
SELECT DISTINCT oi.graph_name, f.source_name, f.source_line, f.source_column, 'ORDER_SORT_FIELD_DEFAULT' AS code,
       f.default_value_sdl AS detail, 'occurrence-orderings' AS stage
  FROM graphitron_order_input oi
  JOIN graphql_ast_input_field_entry f
    ON f.graph_name = oi.graph_name AND f.type_name = oi.type_name AND f.name = oi.sort_field_name
 WHERE oi.graph_name = ?1 AND f.default_value_sdl IS NOT NULL
UNION ALL
-- A @defaultOrder on a field whose @orderBy argument has a default value of its own: the two each say
-- what the list is read in when the client gives no order, and the list has one default.
SELECT DISTINCT dd.graph_name, dd.source_name, dd.source_line, dd.source_column, 'ORDER_DEFAULTS_DISAGREE',
       a.coordinate, 'occurrence-orderings'
  FROM graphitron_directive_application da
  JOIN graphitron_argument a ON a.graph_name = da.graph_name AND a.coordinate = da.coordinate
  JOIN graphitron_field f
    ON f.graph_name = a.graph_name AND f.type_name = a.type_name AND f.field_name = a.field_name
  JOIN graphitron_directive_application dd
    ON dd.graph_name = f.graph_name AND dd.coordinate = f.coordinate AND dd.directive_name = 'defaultOrder'
 WHERE da.graph_name = ?1 AND da.directive_name = 'orderBy' AND a.default_value_sdl IS NOT NULL
   AND dd.source_name IS NOT NULL
