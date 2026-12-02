-- A @table's spelling: the name it gives, or on a bare @table the type's own name, which writes no
-- entry row and so is the application's coordinate. The first application per type, as the rules
-- judging a @table read it. A qualified spelling binds the schema and the name; an unqualified one,
-- whose namespace half is null, matches on its name in any of the graph's catalogs.
SELECT sp.graph_name,
       sp.spelling,
       st.source_name AS table_source_name,
       st.table_schema,
       st.table_name,
       CAST(COUNT(*) OVER (PARTITION BY sp.graph_name, sp.spelling) AS INTEGER) AS candidates
  FROM (SELECT DISTINCT a.graph_name,
               COALESCE(te.table_ref, a.coordinate) AS spelling,
               te.table_ref_namespace_part_upper AS namespace_part_upper,
               COALESCE(te.table_ref_name_part_upper, UPPER(a.coordinate)) AS name_part_upper
          FROM graphql_directive_application a
          LEFT JOIN graphitron_ast_table_entry te
            ON te.graph_name = a.graph_name AND te.source_name = a.source_name
           AND te.source_line = a.source_line AND te.source_column = a.source_column
         WHERE a.graph_name = ?1 AND a.directive_name = 'table' AND a.ordinal = 0) sp
  JOIN store_graph_source m ON m.graph_name = sp.graph_name
  JOIN sql_table st
    ON st.source_name = m.source_name AND st.table_name_upper = sp.name_part_upper
 WHERE sp.graph_name = ?1
   AND (sp.namespace_part_upper IS NULL OR st.table_schema_upper = sp.namespace_part_upper)
