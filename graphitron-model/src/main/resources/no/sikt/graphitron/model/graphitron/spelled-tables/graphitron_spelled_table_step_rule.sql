-- The table a path element names, at any site and whether the path was written as a list or as one
-- object: the element's application is a @reference, or a @referenceFor naming its participant. An
-- ordering's path is neither, its elements hanging off a fields element rather than an application.
-- Matched as a @table's spelling is.
SELECT sp.graph_name,
       sp.spelling,
       st.source_name AS table_source_name,
       st.table_schema,
       st.table_name,
       CAST(COUNT(*) OVER (PARTITION BY sp.graph_name, sp.spelling) AS INTEGER) AS candidates
  FROM (SELECT DISTINCT s.graph_name,
               s.table_ref AS spelling,
               s.table_ref_namespace_part_upper AS namespace_part_upper,
               s.table_ref_name_part_upper AS name_part_upper
          FROM graphitron_ast_reference_table_step_entry s
          JOIN graphitron_ast_reference_element_entry e
            ON e.graph_name = s.graph_name AND e.source_name = s.source_name
           AND e.source_line = s.source_line AND e.source_column = s.source_column
          JOIN graphql_ast_directive_application_entry a
            ON a.graph_name = e.graph_name AND a.source_name = e.source_name
           AND a.source_line = e.application_line AND a.source_column = e.application_column
         WHERE s.graph_name = ?1
           AND (a.name = 'reference'
                OR EXISTS (SELECT 1 FROM graphitron_ast_reference_for_entry f
                            WHERE f.graph_name = a.graph_name AND f.source_name = a.source_name
                              AND f.source_line = a.source_line AND f.source_column = a.source_column))) sp
  JOIN store_graph_source m ON m.graph_name = sp.graph_name
  JOIN sql_table st
    ON st.source_name = m.source_name AND st.table_name_upper = sp.name_part_upper
 WHERE sp.graph_name = ?1
   AND (sp.namespace_part_upper IS NULL OR st.table_schema_upper = sp.namespace_part_upper)
