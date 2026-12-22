-- Table-shaped type rule: the rows the table-types stage writes into graphitron_table_shaped_type.
-- An object or interface type whose first @table application is written, whether or not the
-- catalog resolves it, unless the schema binds the type to a root operation: a root with @table is
-- refused on its own, and a root is where occurrences start, not where they end. The kind is the
-- expanded schema's, the macro-minted types among it. One row per type.
SELECT a.graph_name, a.coordinate AS type_name, ty.kind AS named_type_kind
  FROM graphql_directive_application a
  JOIN graphitron_type ty ON ty.graph_name = a.graph_name AND ty.type_name = a.coordinate
 WHERE a.graph_name = ?1 AND a.directive_name = 'table' AND a.ordinal = 0
   AND ty.kind IN ('OBJECT', 'INTERFACE')
   AND NOT EXISTS (SELECT 1 FROM graphql_root_operation r
                    WHERE r.graph_name = a.graph_name AND r.type_name = a.coordinate)
