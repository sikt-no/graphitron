-- A field whose name is not camelCase, anchored at both ends, and the rename an editor offers: each
-- underscore dropped and the letter after it raised, the first character lowered, which is the
-- split-on-underscore spelling. Names are ASCII by the grammar, so the letters are these twenty-six.
-- The rename is withheld where the position is a description the declaration was reported at, a
-- rename there replacing the prose of the author, and where the candidate is not a camelCase name or
-- is the name it started from.
SELECT c.graph_name,
       'field-names-camel-case' AS lint_rule,
       c.source_name,
       c.source_line,
       c.source_column,
       c.source_name || ':' || c.source_line || ':' || c.source_column AS place,
       'Field name ''' || c.name || ''' should be camelCase.' AS message,
       CASE WHEN c.fixed THEN 'Rename field to camelCase' END AS fix_description,
       c.source_line AS start_line,
       c.source_column AS start_column,
       c.source_line AS end_line,
       c.source_column + LENGTH(c.name) AS end_column,
       CASE WHEN c.fixed THEN c.camel END AS replacement
  FROM (
    SELECT j.*,
           j.at_name AND j.camel <> j.name AND REGEXP_LIKE(j.camel, '^[a-z][A-Za-z0-9]*$') AS fixed
      FROM (
        SELECT k.*, LOWER(LEFT(k.joined, 1)) || SUBSTRING(k.joined, 2) AS camel
          FROM (
            SELECT t.graph_name, t.source_name, t.source_line, t.source_column, t.name,
                   t.description IS NULL AS at_name,
                   REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(t.name,
                 '_a', 'A'),
                 '_b', 'B'),
                 '_c', 'C'),
                 '_d', 'D'),
                 '_e', 'E'),
                 '_f', 'F'),
                 '_g', 'G'),
                 '_h', 'H'),
                 '_i', 'I'),
                 '_j', 'J'),
                 '_k', 'K'),
                 '_l', 'L'),
                 '_m', 'M'),
                 '_n', 'N'),
                 '_o', 'O'),
                 '_p', 'P'),
                 '_q', 'Q'),
                 '_r', 'R'),
                 '_s', 'S'),
                 '_t', 'T'),
                 '_u', 'U'),
                 '_v', 'V'),
                 '_w', 'W'),
                 '_x', 'X'),
                 '_y', 'Y'),
                 '_z', 'Z'),
                 '_', '') AS joined
              FROM graphql_ast_field_definition_entry t
             WHERE t.graph_name = ?1
               AND NOT REGEXP_LIKE(t.name, '^[a-z][A-Za-z0-9]*$')
               AND EXISTS (SELECT 1 FROM store_graph_source_input i
                            WHERE i.graph_name = t.graph_name AND i.source_name = t.source_name)
               AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                                WHERE x.graph_name = t.graph_name AND x.source_name = t.source_name
                                  AND x.source_line = t.source_line AND x.source_column = t.source_column)
               AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                                WHERE r.graph_name = t.graph_name AND r.rule_id = 'field-names-camel-case')
          ) k
      ) j
  ) c
