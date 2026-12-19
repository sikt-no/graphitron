-- The write a mutation-root field runs and the table it mutates: the table its author declares, by
-- the @table of the type an insert or an update returns, or by @mutation(table:). Never the table a
-- field of a payload it returns is bound to: such a field reads under the written table, as any
-- field reads under its source. Where the two declarations disagree there is no row, and
-- WRITE_TABLES_DISAGREE is the defect; where a spelling is ambiguous it declares no table.
-- The write each mutation-root field runs, joined to the one table its declarations agree on.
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
                -- The first reads every insert and update producer: the join above keeps those
                -- with a @mutation application, as the second, reading the application, does.
                -- The table the return names with its own @table. The author's binding and not the
                -- resolved one, which also holds the table a @routine returning the same type
                -- lands on.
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
