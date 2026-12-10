-- Claim element rule: the rows the path-claims stage writes into graphitron_join_path_claim_element.
-- Each written element of a claim whose element's type the graph has, from the path's first place on,
-- at the position its step takes, with whether it is the last of its list, whether it is the claim's
-- only element, and whether it names a key, written and resolved, or a table. The flags are CASE
-- expressions rather than bare EXISTS, so each is a plain boolean value.
SELECT c.graph_name, c.element_coordinate AS claim_coordinate, c.target_type AS claim_target_type,
       e.place - c.first_place AS position, e.place, e.source_name, e.element_line, e.element_column,
       e.as_name,
       CASE WHEN NOT EXISTS (SELECT 1 FROM graphitron_ast_path_entry e1
                              WHERE e1.graph_name = e.graph_name AND e1.source_name = e.source_name
                                AND e1.anchor_line = e.anchor_line
                                AND e1.anchor_column = e.anchor_column AND e1.place = e.place + 1)
            THEN TRUE ELSE FALSE END AS last_element,
       CASE WHEN e.place = 0
                 AND NOT EXISTS (SELECT 1 FROM graphitron_ast_path_entry e1
                                  WHERE e1.graph_name = e.graph_name AND e1.source_name = e.source_name
                                    AND e1.anchor_line = e.anchor_line
                                    AND e1.anchor_column = e.anchor_column AND e1.place = 1)
            THEN TRUE ELSE FALSE END AS sole,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_path_element_written_key k
                          WHERE k.graph_name = e.graph_name AND k.source_name = e.source_name
                            AND k.source_line = e.element_line AND k.source_column = e.element_column)
              OR EXISTS (SELECT 1 FROM graphitron_path_element_written_primary_key pk
                          WHERE pk.graph_name = e.graph_name AND pk.source_name = e.source_name
                            AND pk.source_line = e.element_line
                            AND pk.source_column = e.element_column)
            THEN TRUE ELSE FALSE END AS has_key,
       CASE WHEN EXISTS (SELECT 1 FROM graphitron_path_element_table t
                          WHERE t.graph_name = e.graph_name AND t.source_name = e.source_name
                            AND t.source_line = e.element_line AND t.source_column = e.element_column)
            THEN TRUE ELSE FALSE END AS has_table
  FROM graphitron_join_path_claim c
  JOIN graphitron_ast_path_entry e
    ON e.graph_name = c.graph_name AND e.source_name = c.source_name
   AND e.anchor_line = c.source_line AND e.anchor_column = c.source_column
   AND e.place >= c.first_place
 WHERE c.graph_name = ?1 AND c.single_valued IS NOT NULL
