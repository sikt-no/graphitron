-- The write a mutation-root field runs and the table it mutates, by the generator's precedence:
-- the table every table it is read on agrees on: for an insert or an update, the table the return's
-- @table names, directly or through the fields of the type it returns that re-read the written rows,
-- however many; and the table @mutation(table:) names. Where they disagree there is no row, and
-- WRITE_TABLES_DISAGREE is the defect; where a spelling is ambiguous it is not a table it is read on.
-- The write each mutation-root field runs, joined to the one table the tables it is read on agree on.
SELECT w.graph_name,
       w.type_name,
       w.field_name,
       p.kind,
       CASE WHEN p.kind = 'INSERT' THEN NULL
            WHEN m.multi_row THEN 'MANY' ELSE 'ONE' END AS matches,
       w.source_name,
       w.source_line,
       w.source_column,
       a.table_source_name,
       a.table_schema,
       a.table_name
  FROM graphitron_producer_mutation w
  JOIN graphitron_producer p
    ON p.graph_name = w.graph_name AND p.type_name = w.type_name AND p.field_name = w.field_name
  JOIN graphitron_ast_mutation_entry m
    ON m.graph_name = w.graph_name AND m.source_name = w.source_name
   AND m.source_line = w.source_line AND m.source_column = w.source_column
  JOIN (SELECT c.graph_name, c.type_name, c.field_name,
               MIN(c.table_source_name) AS table_source_name, MIN(c.table_schema) AS table_schema,
               MIN(c.table_name) AS table_name
          FROM (
                -- The first two read every insert and update producer: the join above keeps those
                -- with a @mutation application, as the third, reading the application, does.
                -- The table the return names with its own @table: the target's, or that of each
                -- field of the type the write returns that re-reads the written rows. The author's
                -- binding and not the resolved one, which also holds the table a @routine returning
                -- the same type lands on.
                SELECT w.graph_name, w.type_name, w.field_name, b.table_source_name, b.table_schema,
                       b.table_name
                  FROM graphitron_producer w
                  JOIN graphitron_field_target ft
                    ON ft.graph_name = w.graph_name AND ft.type_name = w.type_name
                   AND ft.field_name = w.field_name
                  JOIN graphitron_tabletype b
                    ON b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name
                 WHERE w.graph_name = ?1 AND (w.kind IN ('INSERT', 'UPDATE'))
                UNION
                SELECT w.graph_name, w.type_name, w.field_name, b.table_source_name, b.table_schema,
                       b.table_name
                  FROM graphitron_producer w
                  JOIN graphitron_field_target ft
                    ON ft.graph_name = w.graph_name AND ft.type_name = w.type_name
                   AND ft.field_name = w.field_name
                  JOIN graphitron_producer reread
                    ON reread.graph_name = ft.graph_name AND reread.type_name = ft.target_type_name
                   AND reread.kind = 'LOOKUP'
                  JOIN graphitron_field_target rt
                    ON rt.graph_name = reread.graph_name AND rt.type_name = reread.type_name
                   AND rt.field_name = reread.field_name
                  JOIN graphitron_tabletype b
                    ON b.graph_name = rt.graph_name AND b.type_name = rt.target_type_name
                 WHERE w.graph_name = ?1 AND (w.kind IN ('INSERT', 'UPDATE')
                   -- A type of no table of its own; a table type's lookups are its children, not a
                   -- re-read.
                   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type own
                                    WHERE own.graph_name = ft.graph_name
                                      AND own.type_name = ft.target_type_name))
                UNION
                -- The table @mutation(table:) names, where its spelling names one.
                SELECT w.graph_name, w.type_name, w.field_name, s.table_source_name, s.table_schema,
                       s.table_name
                  FROM graphitron_producer_mutation w
                  JOIN graphitron_ast_mutation_entry m
                    ON m.graph_name = w.graph_name AND m.source_name = w.source_name
                   AND m.source_line = w.source_line AND m.source_column = w.source_column
                  JOIN graphitron_spelled_table s
                    ON s.graph_name = m.graph_name AND s.spelling = m.table_ref AND s.candidates = 1
                 WHERE w.graph_name = ?1
               ) c
         WHERE c.graph_name = ?1
         GROUP BY c.graph_name, c.type_name, c.field_name
        HAVING COUNT(DISTINCT c.table_source_name || '.' || c.table_schema || '.' || c.table_name) = 1) a
    ON a.graph_name = w.graph_name AND a.type_name = w.type_name AND a.field_name = w.field_name
 WHERE w.graph_name = ?1
