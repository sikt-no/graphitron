-- Identifying write clause rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_occurrence_identifying_write_clause, off graphitron_occurrence_identifying_write_column
-- just staged. One clause per column of the written table an update's or a delete's input binds, read
-- off the roles of all its bindings, which agree where there are several. WHERE: some binding holds it
-- as a KEY or a FILTER, or a node id of the written table's own node drops it beside a binding that
-- would set it, since an update does not move the row its id names. SET: every binding sets it, which
-- only an update does. A column only dropped has no row: the key alone names the row. A column is
-- never both, the WHERE winning over a SET, so a column the statement matches on is never written.
-- may_be_absent: every binding of the column is one a call may give no value, so the column may be
-- left out of a call.
SELECT c.graph_name, c.coordinate, c.column_name, c.kind,
       CASE WHEN MAX(CASE WHEN c.role IN ('KEY', 'FILTER', 'DROPPED') THEN 1 ELSE 0 END) = 1 THEN 'WHERE'
            ELSE 'SET' END AS clause,
       MIN(CASE WHEN oo.coordinate IS NULL THEN 0 ELSE 1 END) = 1 AS may_be_absent,
       c.table_source_name, c.table_schema, c.table_name
  FROM graphitron_occurrence_identifying_write_column c
  LEFT JOIN graphitron_occurrence_optional oo
    ON oo.graph_name = c.graph_name AND oo.coordinate = c.input_coordinate
 WHERE c.graph_name = ?1
 GROUP BY c.graph_name, c.coordinate, c.column_name, c.kind, c.table_source_name, c.table_schema, c.table_name
HAVING MAX(CASE WHEN c.role <> 'DROPPED' THEN 1 ELSE 0 END) = 1
