-- The @mutation write defects the anchor stage decides from what the @mutation application says,
-- before any table is resolved.
-- An insert written multiRow, at its @mutation: an insert writes one row per input and matches none,
-- so a flag letting one input match several rows has nothing to say there.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column,
       'INSERT_MULTI_ROW' AS code, CAST(NULL AS VARCHAR) AS detail, 'anchor' AS stage
  FROM graphitron_ast_mutation_entry m
 WHERE m.graph_name = ?1 AND m.operation = 'INSERT' AND m.multi_row
UNION ALL
-- failOnMissing on an insert or an update, at its @mutation: the flag says what a delete does with a key
-- that matches no row, and graphitron reads it on a delete only. The detail is the verb.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column,
       'FAIL_ON_MISSING_OFF_DELETE', m.operation, 'anchor'
  FROM graphitron_ast_mutation_entry m
 WHERE m.graph_name = ?1 AND m.operation IN ('INSERT', 'UPDATE') AND m.fail_on_missing
