-- A @mutation's table: the first application per field, and only one naming its table, as the
-- rules reading a write's table read it. Matched as a @table's spelling is.
SELECT sp.graph_name,
       sp.spelling,
       st.source_name AS table_source_name,
       st.table_schema,
       st.table_name,
       CAST(COUNT(*) OVER (PARTITION BY sp.graph_name, sp.spelling) AS INTEGER) AS candidates
  FROM (SELECT DISTINCT me.graph_name,
               me.table_ref AS spelling,
               me.table_ref_namespace_part_upper AS namespace_part_upper,
               me.table_ref_name_part_upper AS name_part_upper
          FROM graphitron_ast_mutation_entry me
          JOIN graphql_directive_application a
            ON a.graph_name = me.graph_name AND a.source_name = me.source_name
           AND a.source_line = me.source_line AND a.source_column = me.source_column
         WHERE me.graph_name = ?1 AND me.table_ref IS NOT NULL
           AND a.directive_name = 'mutation' AND a.ordinal = 0) sp
  JOIN store_graph_source m ON m.graph_name = sp.graph_name
  JOIN sql_table st
    ON st.source_name = m.source_name AND st.table_name_upper = sp.name_part_upper
 WHERE sp.graph_name = ?1
   AND (sp.namespace_part_upper IS NULL OR st.table_schema_upper = sp.namespace_part_upper)
