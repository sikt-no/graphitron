-- What an @error type declares that no error can fill, and what its handlers write that their kind
-- does not take. The fields the store reads off the matched exception are ERROR_FIELD_UNREADABLE's.
--
-- An @error type without path or message, at its @error: both are graphitron's to fill for every
-- error, so the type declares both. The detail is the missing field, both where both are.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column,
       'ERROR_TYPE_SHAPE' AS code,
       CASE WHEN m.has_path THEN 'lacks message: String!'
            WHEN m.has_message THEN 'lacks path: [String!]!'
            ELSE 'lacks path: [String!]! and message: String!' END AS detail,
       'anchor' AS stage
  FROM (SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
               EXISTS (SELECT 1 FROM graphql_field f
                        WHERE f.graph_name = a.graph_name AND f.type_name = a.coordinate
                          AND f.field_name = 'path') AS has_path,
               EXISTS (SELECT 1 FROM graphql_field f
                        WHERE f.graph_name = a.graph_name AND f.type_name = a.coordinate
                          AND f.field_name = 'message') AS has_message
          FROM graphql_directive_application a
         WHERE a.graph_name = ?1 AND a.directive_name = 'error' AND a.ordinal = 0) m
 WHERE NOT (m.has_path AND m.has_message)
UNION ALL
-- One of the two declared as another type, at the field: graphitron fills path with a list of
-- strings and message with a string, never null.
SELECT f.graph_name, f.source_name, f.source_line, f.source_column,
       'ERROR_TYPE_SHAPE',
       CASE f.field_name WHEN 'path' THEN 'path is not [String!]!' ELSE 'message is not String!' END,
       'anchor'
  FROM graphql_directive_application a
  JOIN graphql_field f ON f.graph_name = a.graph_name AND f.type_name = a.coordinate
 WHERE a.graph_name = ?1 AND (a.directive_name = 'error' AND a.ordinal = 0
   AND (f.field_name = 'path' AND f.type_sdl <> '[String!]!'
        OR f.field_name = 'message' AND f.type_sdl <> 'String!'))
UNION ALL
-- A @field on path or message, at the @field: neither is read off the exception. What a @field names on
-- any other field, a blank name with it, is judged by ERROR_FIELD_UNREADABLE.
SELECT fa.graph_name, fa.source_name, fa.source_line, fa.source_column,
       'ERROR_TYPE_SHAPE', '@field on ' || f.field_name, 'anchor'
  FROM graphql_directive_application a
  JOIN graphql_field f ON f.graph_name = a.graph_name AND f.type_name = a.coordinate
  JOIN graphql_directive_application fa
    ON fa.graph_name = f.graph_name AND fa.coordinate = f.type_name || '.' || f.field_name
   AND fa.directive_name = 'field' AND fa.ordinal = 0
 WHERE a.graph_name = ?1 AND (a.directive_name = 'error' AND a.ordinal = 0
   AND f.field_name IN ('path', 'message'))
UNION ALL
-- A handler writing an argument its kind does not read, or a GENERIC one naming no class, at the
-- handler: a GENERIC handler matches an exception class and reads no SQL state or code, and a
-- VALIDATION one matches nothing and takes each violation's own message. A null or blank argument
-- counts as none. className on a VALIDATION handler and what a DATABASE one takes are the walk's. The
-- detail is the first such argument by name, className where it is what a GENERIC handler lacks.
SELECT s.graph_name, s.source_name, s.source_line, s.source_column,
       'ERROR_HANDLER_SHAPE',
       CASE WHEN s.classless THEN 'GENERIC without className' ELSE s.handler || ' with ' || s.argument_name END,
       'anchor'
  FROM (SELECT h.graph_name, h.source_name, h.source_line, h.source_column, h.handler,
               EXISTS (SELECT 1 FROM graphitron_ast_error_generic_handler_entry g
                        WHERE g.graph_name = h.graph_name AND g.source_name = h.source_name
                          AND g.source_line = h.source_line AND g.source_column = h.source_column
                          AND NOT REGEXP_LIKE(COALESCE(g.class_name, ''), '\S')) AS classless,
               (SELECT MIN(v.object_field_name) FROM graphql_ast_value_entry v
                 WHERE v.graph_name = h.graph_name AND v.source_name = h.source_name
                   AND v.parent_line = h.source_line AND v.parent_column = h.source_column
                   AND (h.handler = 'GENERIC' AND v.object_field_name IN ('sqlState', 'code')
                        OR h.handler = 'VALIDATION'
                           AND v.object_field_name IN ('sqlState', 'code', 'matches', 'description'))
                   AND REGEXP_LIKE(COALESCE(v.written_text, ''), '\S')) AS argument_name
          FROM graphitron_ast_error_handler_entry h
         WHERE h.graph_name = ?1) s
 WHERE s.classless OR s.argument_name IS NOT NULL
