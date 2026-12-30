-- Ordering key hop rule: the rows the occurrence-orderings stage writes into
-- graphitron_occurrence_ordering_key_hop.
-- One hop of a key's path: from the table the hop before it landed on, or at the first from the table
-- the occurrence binds, the one candidate its element offers from there, as graphitron_path_element_key's
-- subtypes state them and a join path's step reads them. A written foreign key is ridden either way, the
-- way it points where it leaves the table holding it; one the element names a table beside, or one
-- inferred from that table, is ridden so it lands on that table; a key from a table to itself is one candidate, ridden forward,
-- the way it points; and a function's result reaches the named table by that table's primary key, its
-- columns matched by name among the result's, as sql_name_matched_key_column states. A key hop reaches one row as
-- sql_referential_constraint_reach states the key does ridden that way, a matched one always. An
-- element offering no candidate or several from where it stands is no hop, and the path ends there:
-- SORT_KEY_PATH_UNRESOLVED or ROUTE_AMBIGUOUS. Its rows are written a hop at a time, the rule reading
-- the hop before from the table it feeds. A run states the hop ?2.
SELECT c.graph_name, c.coordinate, c.choice, c.bound, c.position, c.hop,
       c.from_source_name, c.from_schema, c.from_table, c.to_source_name, c.to_schema, c.to_table,
       c.to_one, c.kind
  FROM (
    SELECT x.graph_name, x.coordinate, x.choice, x.bound, x.position, x.hop,
           x.from_source_name, x.from_schema, x.from_table,
           CASE WHEN pk.kind = 'MATCHED_PRIMARY_KEY' THEN pk.constraint_source_name
                WHEN rc.source_name = x.from_source_name AND rc.table_schema = x.from_schema
                 AND rc.table_name = x.from_table THEN rc.referenced_source_name
                ELSE rc.source_name END AS to_source_name,
           CASE WHEN pk.kind = 'MATCHED_PRIMARY_KEY' THEN pk.constraint_schema
                WHEN rc.source_name = x.from_source_name AND rc.table_schema = x.from_schema
                 AND rc.table_name = x.from_table THEN rc.referenced_schema
                ELSE rc.table_schema END AS to_schema,
           CASE WHEN pk.kind = 'MATCHED_PRIMARY_KEY' THEN pk.constraint_table
                WHEN rc.source_name = x.from_source_name AND rc.table_schema = x.from_schema
                 AND rc.table_name = x.from_table THEN rc.referenced_table
                ELSE rc.table_name END AS to_table,
           CASE WHEN pk.kind = 'MATCHED_PRIMARY_KEY' THEN TRUE ELSE rr.to_one END AS to_one,
           CASE WHEN pk.kind = 'MATCHED_PRIMARY_KEY' THEN 'MATCHED' ELSE 'KEY' END AS kind,
           CAST(COUNT(*) OVER (PARTITION BY x.graph_name, x.coordinate, x.choice, x.bound, x.position)
                AS INTEGER) AS candidates
      FROM (
        SELECT k.graph_name, k.coordinate, k.choice, k.bound, k.position, e.position AS hop,
               e.source_name, e.source_line, e.source_column,
               CASE WHEN e.position = 0 THEN bt.table_source_name ELSE p.to_source_name END AS from_source_name,
               CASE WHEN e.position = 0 THEN bt.table_schema ELSE p.to_schema END AS from_schema,
               CASE WHEN e.position = 0 THEN bt.table_name ELSE p.to_table END AS from_table
          FROM graphitron_occurrence_ordering_key k
          JOIN graphitron_occurrence_binding_table bt
            ON bt.graph_name = k.graph_name AND bt.coordinate = k.coordinate AND bt.bound = k.bound
          JOIN graphitron_directive_application_authored ra
            ON ra.graph_name = k.graph_name AND ra.coordinate = k.choice
           AND ra.directive_name IN ('defaultOrder', 'order')
          JOIN graphitron_ast_order_field_entry fe
            ON fe.graph_name = ra.graph_name AND fe.source_name = ra.source_name
           AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
           AND fe.position = k.position
          JOIN graphitron_ast_reference_element_entry e
            ON e.graph_name = fe.graph_name AND e.source_name = fe.source_name
           AND e.application_line = fe.source_line AND e.application_column = fe.source_column
          LEFT JOIN graphitron_occurrence_ordering_key_hop p
            ON p.graph_name = k.graph_name AND p.coordinate = k.coordinate AND p.choice = k.choice
           AND p.bound = k.bound AND p.position = k.position AND p.hop = e.position - 1
         WHERE k.graph_name = ?1 AND e.position = ?2 AND k.kind = 'PATH' AND (e.position = 0 OR p.hop IS NOT NULL)
      ) x
      JOIN graphitron_path_element_key pk
        ON pk.graph_name = x.graph_name AND pk.source_name = x.source_name
       AND pk.source_line = x.source_line AND pk.source_column = x.source_column
      LEFT JOIN sql_referential_constraint rc
        ON rc.source_name = pk.constraint_source_name AND rc.table_schema = pk.constraint_schema
       AND rc.table_name = pk.constraint_table AND rc.constraint_name = pk.constraint_name
      LEFT JOIN sql_referential_constraint_reach rr
        ON rr.source_name = rc.source_name AND rr.table_schema = rc.table_schema
       AND rr.table_name = rc.table_name AND rr.constraint_name = rc.constraint_name
       AND rr.direction = CASE WHEN rc.source_name = x.from_source_name AND rc.table_schema = x.from_schema
                                AND rc.table_name = x.from_table THEN 'FORWARD' ELSE 'BACKWARD' END
     WHERE (pk.kind = 'WRITTEN_FOREIGN_KEY' AND NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_table_step_entry w
                                 WHERE w.graph_name = pk.graph_name AND w.source_name = pk.source_name
                                   AND w.source_line = pk.source_line AND w.source_column = pk.source_column
                                   AND TRIM(w.table_ref) <> '')
            -- Leaving the table holding it, forward; else leaving the table it references, backward.
            AND ((rc.source_name = x.from_source_name AND rc.table_schema = x.from_schema
                  AND rc.table_name = x.from_table)
                 OR (rc.referenced_source_name = x.from_source_name AND rc.referenced_schema = x.from_schema
                     AND rc.referenced_table = x.from_table)))
        OR (pk.kind IN ('WRITTEN_FOREIGN_KEY', 'INFERRED_FOREIGN_KEY')
            AND ((rc.source_name = x.from_source_name AND rc.table_schema = x.from_schema
                  AND rc.table_name = x.from_table
                  AND EXISTS (SELECT 1 FROM graphitron_path_element_table t
                               WHERE t.graph_name = pk.graph_name AND t.source_name = pk.source_name
                                 AND t.source_line = pk.source_line AND t.source_column = pk.source_column
                                 AND t.table_source_name = rc.referenced_source_name
                                 AND t.table_schema = rc.referenced_schema AND t.table_name = rc.referenced_table))
                 OR (rc.referenced_source_name = x.from_source_name AND rc.referenced_schema = x.from_schema
                     AND rc.referenced_table = x.from_table
                     AND EXISTS (SELECT 1 FROM graphitron_path_element_table t
                                  WHERE t.graph_name = pk.graph_name AND t.source_name = pk.source_name
                                    AND t.source_line = pk.source_line AND t.source_column = pk.source_column
                                    AND t.table_source_name = rc.source_name AND t.table_schema = rc.table_schema
                                    AND t.table_name = rc.table_name))))
        OR (pk.kind = 'MATCHED_PRIMARY_KEY'
            AND EXISTS (SELECT 1 FROM sql_name_matched_key_column n
                         WHERE n.source_name = x.from_source_name AND n.table_schema = x.from_schema
                           AND n.table_name = x.from_table AND n.to_source_name = pk.constraint_source_name
                           AND n.to_schema = pk.constraint_schema AND n.to_table = pk.constraint_table))
  ) c
 WHERE c.candidates = 1
