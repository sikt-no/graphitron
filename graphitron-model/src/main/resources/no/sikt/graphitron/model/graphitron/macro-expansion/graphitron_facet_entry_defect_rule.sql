-- What an @asFacet or the connection surfacing it states that no facet can be, off the bindings and
-- the carriers the macro-expansion stage has just written.
-- An @asFacet that binds nothing, at the @asFacet: graphitron_facet_binding holds every one that
-- counts the values of one column, so an application with no row there is one that does not, and
-- which of the rules it breaks is the detail. The decision is the binding rule's; only its reason is
-- told here, in the order an author would meet them.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'FACET_BINDING_MALFORMED' AS code,
       CASE WHEN f.non_null THEN 'the field is non-null'
            WHEN f.named_type = 'ID' THEN 'the field is an ID'
            WHEN t.kind = 'INPUT_OBJECT' THEN 'the field is an input object'
            WHEN EXISTS (SELECT 1 FROM graphql_directive_application b
                          WHERE b.graph_name = a.graph_name AND b.coordinate = a.coordinate
                            AND b.directive_name = 'condition')
              THEN '@condition beside it'
            WHEN EXISTS (SELECT 1 FROM graphql_directive_application b
                          WHERE b.graph_name = a.graph_name AND b.coordinate = a.coordinate
                            AND b.directive_name = 'nodeId')
              THEN '@nodeId beside it' END AS detail,
       'macro-expansion' AS stage
  FROM graphql_directive_application a
  JOIN graphitron_field f ON f.graph_name = a.graph_name AND f.coordinate = a.coordinate
  LEFT JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type
 WHERE a.graph_name = ?1 AND (a.directive_name = 'asFacet' AND a.ordinal = 0
   AND NOT EXISTS (SELECT 1 FROM graphitron_facet_binding b
                    WHERE b.graph_name = f.graph_name AND b.type_name = f.type_name
                      AND b.field_name = f.field_name))
UNION ALL
-- A connection two of whose facets have one name, at its @asConnection: each facet is a field of the
-- one facets object, so graphitron_connection_facet keeps the first and the second would be counted
-- nowhere. Counted over every facet field its arguments reach, one input type taken twice among them.
-- The detail is the first such name.
SELECT r.graph_name, r.source_name, r.source_line, r.source_column,
       'FACET_NAME_REPEATED', MIN(r.facet_name), 'macro-expansion'
  FROM (SELECT c.graph_name, c.source_name, c.source_line, c.source_column, b.field_name AS facet_name
          FROM graphitron_connection_carrier c
          JOIN graphql_argument a
            ON a.graph_name = c.graph_name AND a.type_name = c.type_name AND a.field_name = c.field_name
          JOIN graphitron_facet_binding b
            ON b.graph_name = a.graph_name AND b.type_name = a.named_type
         WHERE c.graph_name = ?1
         GROUP BY c.graph_name, c.source_name, c.source_line, c.source_column, b.field_name
        HAVING COUNT(*) > 1) r
 GROUP BY r.graph_name, r.source_name, r.source_line, r.source_column
UNION ALL
-- A totalCount an author declared on a connection as anything but one Int, at the field: graphitron
-- fills it with the count of the rows. A connection may leave it out, and declare it non-null. The
-- detail is the type declared.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'CONNECTION_TOTAL_COUNT_NOT_INT', f.type_sdl, 'macro-expansion'
  FROM graphitron_field_position fp
  JOIN graphitron_field f
    ON f.graph_name = fp.graph_name AND f.type_name = fp.type_name AND f.field_name = fp.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE fp.graph_name = ?1 AND (fp.position = 'TOTAL_COUNT' AND (f.named_type <> 'Int' OR f.is_list))
