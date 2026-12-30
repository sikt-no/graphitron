-- What each written path element of the graph names that nothing answers, as written: its key where
-- that names none, else its table where that does, as graphitron_path_element_unresolved states them,
-- else the routine, else the class and method of the condition written inside it. The walk reads it
-- for the elements it reports ELEMENT_UNRESOLVED at, so the defect names what was not found. An
-- element naming nothing, or a blank name, has no row.
SELECT e.source_name,
       e.element_line,
       e.element_column,
       s.spelling
  FROM graphitron_ast_path_entry e
  JOIN (SELECT u.graph_name, u.source_name, u.source_line, u.source_column, u.spelling,
               CASE WHEN u.part = 'KEY' THEN 0 ELSE 1 END
          FROM graphitron_path_element_unresolved u
         WHERE u.graph_name = ?1
        UNION ALL
        SELECT r.graph_name, r.source_name, r.source_line, r.source_column, r.routine_ref, 2
          FROM graphitron_ast_routine_entry r
         WHERE r.graph_name = ?1
        UNION ALL
        -- A condition's code reference is written inside the element, the element its parent.
        SELECT ae.graph_name, ae.source_name, ae.parent_line, ae.parent_column,
               CASE WHEN c.method IS NULL THEN c.class_name ELSE c.class_name || '.' || c.method END, 3
          FROM graphitron_ast_code_reference_entry c
          JOIN graphql_ast_entry ae
            ON ae.graph_name = c.graph_name AND ae.source_name = c.source_name
           AND ae.source_line = c.source_line AND ae.source_column = c.source_column
         WHERE c.graph_name = ?1 AND ae.parent_line IS NOT NULL)
       s (graph_name, source_name, source_line, source_column, spelling, preference)
    ON s.graph_name = e.graph_name AND s.source_name = e.source_name
   AND s.source_line = e.element_line AND s.source_column = e.element_column
 WHERE e.graph_name = ?1 AND s.spelling <> ''
   -- The first of them, in the order above.
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_element_unresolved u
                    WHERE s.preference > 0 AND u.graph_name = e.graph_name AND u.source_name = e.source_name
                      AND u.source_line = e.element_line AND u.source_column = e.element_column
                      AND (u.part = 'KEY' OR s.preference > 1))
