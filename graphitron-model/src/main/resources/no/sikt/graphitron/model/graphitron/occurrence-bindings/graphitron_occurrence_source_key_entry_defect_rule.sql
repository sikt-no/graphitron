-- Source key defect rule: the rows the occurrence-bindings stage writes into graphitron_entry_defect
-- for a child producer taking keys off its parent's value whose key table has no key: a subject
-- (graphitron_occurrence_source_key_subject) with no graphitron_occurrence_source_key row, at the
-- field's definition. A batch is keyed by the table's primary key, or under a selected row of a table
-- with none by its path's first step where that step rides a key and carries no condition, so there
-- is nothing to tell its parents apart by. The detail is the table. For example Crew.members, read at
-- Stint.crew.members by a condition alone off stint, which has no primary key, gives one
-- KEY_TABLE_WITHOUT_PRIMARY_KEY row naming stint. A path stepping through a routine under such a table
-- is refused alike: its rows would be keyed by the routine's arguments, which no key states.
-- One row per field however many occurrences it is subject at, the detail the first such table by name.
SELECT s.graph_name, d.source_name, d.source_line, d.source_column,
       'KEY_TABLE_WITHOUT_PRIMARY_KEY' AS code, MIN(s.key_table) AS detail, 'occurrence-bindings' AS stage
  FROM graphitron_occurrence_source_key_subject s
  JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE s.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_key k
                    WHERE k.graph_name = s.graph_name AND k.coordinate = s.coordinate)
 GROUP BY s.graph_name, d.source_name, d.source_line, d.source_column
