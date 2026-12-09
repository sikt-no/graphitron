-- A field repeating the name of its own type, and the rename that drops the repeat. The last two
-- tests are what keep Userland from reading as User plus a prefix: the character after the repeat
-- has to start a new word, one that changes under lower-casing and not under upper-casing. The
-- rename is withheld where the position is a description the declaration was reported at.
SELECT c.graph_name,
       'no-typename-prefix' AS lint_rule,
       c.source_name,
       c.source_line,
       c.source_column,
       c.source_name || ':' || c.source_line || ':' || c.source_column AS place,
       'Field ''' || c.type_name || '.' || c.name || ''' is prefixed with its type name; drop the prefix.'
         AS message,
       CASE WHEN c.at_name THEN 'Drop the type-name prefix' END AS fix_description,
       c.source_line AS start_line,
       c.source_column AS start_column,
       c.source_line AS end_line,
       c.source_column + LENGTH(c.name) AS end_column,
       CASE WHEN c.at_name THEN LOWER(LEFT(c.unprefixed, 1)) || SUBSTRING(c.unprefixed, 2) END
         AS replacement
  FROM (
    SELECT t.graph_name, t.source_name, t.source_line, t.source_column, t.name, t.type_name,
           t.description IS NULL AS at_name,
           SUBSTRING(t.name, LENGTH(t.type_name) + 1) AS unprefixed
      FROM graphql_ast_field_definition_entry t
     WHERE t.graph_name = ?1
       AND LENGTH(t.name) > LENGTH(t.type_name)
       AND UPPER(SUBSTRING(t.name, 1, LENGTH(t.type_name))) = UPPER(t.type_name)
       AND SUBSTRING(t.name, LENGTH(t.type_name) + 1, 1) <> LOWER(SUBSTRING(t.name, LENGTH(t.type_name) + 1, 1))
       AND SUBSTRING(t.name, LENGTH(t.type_name) + 1, 1) = UPPER(SUBSTRING(t.name, LENGTH(t.type_name) + 1, 1))
       AND EXISTS (SELECT 1 FROM store_graph_source_input i
                    WHERE i.graph_name = t.graph_name AND i.source_name = t.source_name)
       AND NOT EXISTS (SELECT 1 FROM graphitron_lint_excluded_element x
                        WHERE x.graph_name = t.graph_name AND x.source_name = t.source_name
                          AND x.source_line = t.source_line AND x.source_column = t.source_column)
       AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule r
                        WHERE r.graph_name = t.graph_name AND r.rule_id = 'no-typename-prefix')
  ) c
