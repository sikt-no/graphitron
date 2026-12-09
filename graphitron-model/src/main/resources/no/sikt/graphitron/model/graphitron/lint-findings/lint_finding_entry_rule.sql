-- One rule broken at one written position, as the finding the build reports: lint_violation's rows
-- whose rule the build has not disabled, each with its message and, where the rule offers one and
-- it is safe here, the fix an editor applies. One row per finding; the fix's columns are null on a
-- finding with no fix, the stage writing the fix and its edit only from the rows that carry one.
-- Every fix is one edit today.
SELECT f.graph_name,
       f.lint_rule,
       f.source_name,
       f.source_line,
       f.source_column,
       f.source_name || ':' || f.source_line || ':' || f.source_column AS place,
       -- The wording, by rule and by what the finding is about: the rule alone does not choose it,
       -- a missing description reading one way for a type and another for a root operation's field.
       -- A pair with no wording yields no message, which the supertype's NOT NULL refuses rather
       -- than printing a rule id at an author.
       CASE f.lint_rule || '/' || f.subject_kind
         WHEN 'input-object-name-suffix/NAMED_TYPE'
           THEN 'Input object type ''' || f.subject || ''' should have an ''Input'' suffix.'
         WHEN 'type-names-pascal-case/NAMED_TYPE'
           THEN 'Type name ''' || f.subject || ''' should be PascalCase.'
         WHEN 'enum-values-screaming-snake-case/ENUM_VALUE'
           THEN 'Enum value ''' || f.subject || ''' should be SCREAMING_SNAKE_CASE.'
         WHEN 'input-and-argument-names-camel-case/INPUT_FIELD'
           THEN 'Name ''' || f.subject || ''' should be camelCase.'
         WHEN 'input-and-argument-names-camel-case/FIELD_ARGUMENT'
           THEN 'Name ''' || f.subject || ''' should be camelCase.'
         WHEN 'field-names-camel-case/FIELD'
           THEN 'Field name ''' || f.subject || ''' should be camelCase.'
         WHEN 'no-typename-prefix/FIELD'
           THEN 'Field ''' || f.subject_parent || '.' || f.subject
                || ''' is prefixed with its type name; drop the prefix.'
         WHEN 'types-and-fields-have-descriptions/NAMED_TYPE'
           THEN 'Type ''' || f.subject || ''' should have a description.'
         WHEN 'types-and-fields-have-descriptions/FIELD'
           THEN 'Root-operation field ''' || f.subject || ''' should have a description.'
         WHEN 'deprecations-have-a-reason/DIRECTIVE'
           THEN '@deprecated should carry a non-empty ''reason''.'
         WHEN 'no-deprecated-directive-usage/DIRECTIVE'
           THEN 'Directive @' || f.subject || ' is deprecated; see its description for the replacement.'
         WHEN 'no-deprecated-directive-usage/DIRECTIVE_ARGUMENT'
           THEN 'Argument ''' || f.subject || ''' of @' || f.subject_parent
                || ' is deprecated; see its definition for the replacement.'
         WHEN 'no-deprecated-directive-usage/INPUT_FIELD'
           THEN 'Field ''' || f.subject || ''' of input ''' || f.subject_parent
                || ''' is deprecated; see its definition for the replacement.'
         WHEN 'splitquery-redundant-on-service-child/DIRECTIVE'
           THEN f.subject_parent || ': @splitQuery is redundant on a child @service field; the service'
                || ' call is already batched through a DataLoader. The directive will be ignored.'
       END AS message,
       CASE f.fix
         WHEN 'CAMEL_CASE' THEN 'Rename field to camelCase'
         WHEN 'PREFIX' THEN 'Drop the type-name prefix'
         WHEN 'DESCRIPTION' THEN 'Add a description placeholder'
         WHEN 'REASON' THEN 'Add a reason placeholder'
         WHEN 'SPLIT_QUERY' THEN 'Remove the redundant @splitQuery'
       END AS fix_description,
       f.source_line AS start_line,
       -- The reason goes straight after the directive's name, the character after @deprecated.
       CASE f.fix WHEN 'REASON' THEN f.source_column + 11 ELSE f.source_column END AS start_column,
       f.source_line AS end_line,
       CASE f.fix
         WHEN 'CAMEL_CASE' THEN f.source_column + LENGTH(f.subject)
         WHEN 'PREFIX' THEN f.source_column + LENGTH(f.subject)
         WHEN 'REASON' THEN f.source_column + 11
         -- The bare directive's span is the at sign and its name, the one span a position and a
         -- name give.
         WHEN 'SPLIT_QUERY' THEN f.source_column + 11
         ELSE f.source_column
       END AS end_column,
       CASE f.fix
         WHEN 'CAMEL_CASE' THEN f.camel
         WHEN 'PREFIX' THEN LOWER(LEFT(f.unprefixed, 1)) || SUBSTRING(f.unprefixed, 2)
         -- The placeholder on a line of its own above the declaration, indented to its 1-based
         -- column. The newline's code point is an expression over the row: a constant one is folded
         -- into a Unicode-escaped literal that the definition walks' parser cannot read.
         WHEN 'DESCRIPTION'
           THEN '"""TODO: describe."""' || CHAR(10 + 0 * f.source_column)
                || REPEAT(' ', f.source_column - 1)
         WHEN 'REASON' THEN '(reason: "TODO: describe the deprecation")'
         WHEN 'SPLIT_QUERY' THEN ''
       END AS replacement
  FROM (
    -- Which fix, if any, each finding carries. Each rule withholds its fix on its own terms. The two
    -- renames and the description insert withhold where the position is not the declaration's name,
    -- a described declaration being reported at its description: a rename would replace the
    -- author's prose, and a second description above the first parses as nothing the grammar
    -- admits. The rename withholds again where the candidate is not a camel-case name or is the
    -- name it started from. The reason insert and the @splitQuery deletion withhold where the
    -- application was written with arguments, their spans ending at the directive's name only when
    -- nothing follows it.
    SELECT c.*,
           CASE
             WHEN c.lint_rule = 'field-names-camel-case' AND c.subject_at_position
                  AND c.camel <> c.subject AND REGEXP_LIKE(c.camel, '^[a-z][A-Za-z0-9]*$')
               THEN 'CAMEL_CASE'
             WHEN c.lint_rule = 'no-typename-prefix' AND c.subject_at_position
               THEN 'PREFIX'
             WHEN c.lint_rule = 'types-and-fields-have-descriptions' AND c.subject_at_position
               THEN 'DESCRIPTION'
             WHEN c.lint_rule = 'deprecations-have-a-reason' AND NOT c.with_arguments
               THEN 'REASON'
             WHEN c.lint_rule = 'splitquery-redundant-on-service-child' AND NOT c.with_arguments
               THEN 'SPLIT_QUERY'
           END AS fix
      FROM (
        -- The camel-case candidate: the joined name with its first character lowered.
        SELECT j.*, LOWER(LEFT(j.joined, 1)) || SUBSTRING(j.joined, 2) AS camel
          FROM (
            SELECT v.graph_name, v.lint_rule, v.source_name, v.source_line, v.source_column,
                   v.subject, v.subject_parent, v.subject_kind, v.subject_at_position,
                   -- Each underscore dropped and the letter after it raised, which with the first
                   -- character lowered is the walk's split-on-underscore spelling. Names are ASCII
                   -- by the grammar, so the letters are these twenty-six.
                   REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(v.subject,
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
                 '_', '') AS joined,
                   -- What is left of a field's name once its type's name is dropped.
                   SUBSTRING(v.subject, COALESCE(LENGTH(v.subject_parent), 0) + 1) AS unprefixed,
                   EXISTS (SELECT 1 FROM graphql_ast_applied_argument_entry g
                            WHERE g.graph_name = v.graph_name AND g.source_name = v.source_name
                              AND g.parent_line = v.source_line AND g.parent_column = v.source_column)
                     AS with_arguments
              FROM lint_violation v
             WHERE v.graph_name = ?1
               -- A rule the build disables reports nothing, so it stores nothing here either.
               AND NOT EXISTS (SELECT 1 FROM store_graph_lint_disabled_rule d
                                WHERE d.graph_name = v.graph_name AND d.rule_id = v.lint_rule)
          ) j
      ) c
  ) f
