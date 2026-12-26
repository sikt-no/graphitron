-- The declarations a consumer asked the lint rules to leave alone: every written element whose type,
-- the part of its coordinate before the first dot, matches one of the excludedTypes globs of the
-- graph. A glob is matched whole, its star any run of characters and its question mark any one, and
-- every other character of it as itself, so it is quoted into the expression and only its two
-- wildcards are opened out of the quote.
SELECT d.graph_name,
       d.source_name,
       d.source_line,
       d.source_column
  FROM graphql_ast_element_entry d
 WHERE d.graph_name = ?1
   AND EXISTS (
     SELECT 1 FROM store_graph_lint_excluded_type x
      WHERE x.graph_name = d.graph_name
        AND REGEXP_LIKE(
              CASE WHEN POSITION('.' IN d.coordinate) > 0
                   THEN SUBSTRING(d.coordinate, 1, POSITION('.' IN d.coordinate) - 1)
                   ELSE d.coordinate END,
              '^' || REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(x.type_pattern, '\', '\\'), '.', '\.'), '+', '\+'), '(', '\('), ')', '\)'), '[', '\['), '{', '\{'), '|', '\|'), '^', '\^'), '$', '\$'), '*', '.*'), '?', '.')
                || '$'))
