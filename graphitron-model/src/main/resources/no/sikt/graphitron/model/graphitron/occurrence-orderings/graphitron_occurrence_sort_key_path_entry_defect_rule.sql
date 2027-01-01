-- Sort key path defect rule: the rows the occurrence-orderings stage writes into graphitron_entry_defect.
-- What a sort key's path cannot state, read off the keys each list's choices sort by on each table it
-- binds: an element writing a condition, a hop reaching many rows, an element offering no hop from the
-- table the path stands on or several, and a column the landing table lacks; and a path on a root read
-- over several tables, which has no slot for it. Raised by the occurrence-orderings stage beside its
-- order rule rather than as arms of it, H2 holding a parsed copy of a union at every level of its
-- nesting.
-- A sort key's path element writing a condition: an ordering path follows key joins only. The
-- condition is the code reference written inside the element naming a method; one naming none is
-- CODE_REFERENCE_INCOMPLETE's.
SELECT DISTINCT k.graph_name, fe.source_name, fe.source_line, fe.source_column, 'SORT_KEY_PATH_CONDITION' AS code,
       CAST(NULL AS VARCHAR) AS detail, 'occurrence-orderings' AS stage
  FROM graphitron_occurrence_ordering_key k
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
 WHERE k.graph_name = ?1 AND k.kind = 'PATH'
   AND EXISTS (SELECT 1 FROM graphql_ast_entry ae
                 JOIN graphitron_ast_code_reference_entry c
                   ON c.graph_name = ae.graph_name AND c.source_name = ae.source_name
                  AND c.source_line = ae.source_line AND c.source_column = ae.source_column
                WHERE ae.graph_name = e.graph_name AND ae.source_name = e.source_name
                  AND ae.parent_line = e.source_line AND ae.parent_column = e.source_column
                  AND c.method IS NOT NULL)
UNION ALL
-- A hop of a sort key's path reaching many rows of the table it lands on, which only a foreign key
-- ridden backward can.
SELECT DISTINCT k.graph_name, fe.source_name, fe.source_line, fe.source_column, 'SORT_KEY_PATH_TO_MANY',
       hk.constraint_name, 'occurrence-orderings'
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = k.graph_name AND ra.coordinate = k.choice
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = ra.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
  JOIN graphitron_occurrence_ordering_key_hop h
    ON h.graph_name = k.graph_name AND h.coordinate = k.coordinate AND h.choice = k.choice
   AND h.bound = k.bound AND h.position = k.position
  JOIN graphitron_occurrence_ordering_key_hop_key hk
    ON hk.graph_name = h.graph_name AND hk.coordinate = h.coordinate AND hk.choice = h.choice
   AND hk.bound = h.bound AND hk.position = h.position AND hk.hop = h.hop
 WHERE k.graph_name = ?1 AND k.kind = 'PATH' AND NOT h.to_one
UNION ALL
-- An element of a sort key's path, reached by the hops before it and naming a key or a table, that
-- offers no hop from the table the path stands on, the bound table at the first: none of its
-- candidates leaves that table, which is SORT_KEY_PATH_UNRESOLVED at the fields element naming the key
-- it writes, or the table where it writes none; or several do, which is ROUTE_AMBIGUOUS at the element,
-- as a join path's element is. The candidates are counted as the hop rule counts them.
SELECT DISTINCT a.graph_name,
       CASE WHEN a.candidates > 1 THEN a.element_source_name ELSE a.source_name END,
       CASE WHEN a.candidates > 1 THEN a.element_line ELSE a.source_line END,
       CASE WHEN a.candidates > 1 THEN a.element_column ELSE a.source_column END,
       CASE WHEN a.candidates > 1 THEN 'ROUTE_AMBIGUOUS' ELSE 'SORT_KEY_PATH_UNRESOLVED' END,
       CASE WHEN a.candidates > 1 THEN CAST(NULL AS VARCHAR) ELSE a.named END,
       'occurrence-orderings'
  FROM (
    SELECT x.graph_name, x.source_name, x.source_line, x.source_column,
           x.element_source_name, x.element_line, x.element_column,
           COALESCE(MIN(CASE WHEN pk.kind IN ('WRITTEN_FOREIGN_KEY', 'WRITTEN_PRIMARY_KEY')
                             THEN pk.constraint_name END), MIN(ts.table_ref)) AS named,
           SUM(CASE WHEN (pk.kind = 'WRITTEN_FOREIGN_KEY' AND NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_table_step_entry w
                                 WHERE w.graph_name = pk.graph_name AND w.source_name = pk.source_name
                                   AND w.source_line = pk.source_line AND w.source_column = pk.source_column
                                   AND TRIM(w.table_ref) <> '')
                          AND ((rc.source_name = x.from_source_name AND rc.table_schema = x.from_schema
                                AND rc.table_name = x.from_table)
                               OR (rc.referenced_source_name = x.from_source_name
                                   AND rc.referenced_schema = x.from_schema
                                   AND rc.referenced_table = x.from_table)))
                      OR (pk.kind IN ('WRITTEN_FOREIGN_KEY', 'INFERRED_FOREIGN_KEY')
                          AND ((rc.source_name = x.from_source_name AND rc.table_schema = x.from_schema
                                AND rc.table_name = x.from_table
                                AND EXISTS (SELECT 1 FROM graphitron_path_element_table t
                                             WHERE t.graph_name = pk.graph_name AND t.source_name = pk.source_name
                                               AND t.source_line = pk.source_line
                                               AND t.source_column = pk.source_column
                                               AND t.table_source_name = rc.referenced_source_name
                                               AND t.table_schema = rc.referenced_schema
                                               AND t.table_name = rc.referenced_table))
                               OR (rc.referenced_source_name = x.from_source_name
                                   AND rc.referenced_schema = x.from_schema
                                   AND rc.referenced_table = x.from_table
                                   AND EXISTS (SELECT 1 FROM graphitron_path_element_table t
                                                WHERE t.graph_name = pk.graph_name AND t.source_name = pk.source_name
                                                  AND t.source_line = pk.source_line
                                                  AND t.source_column = pk.source_column
                                                  AND t.table_source_name = rc.source_name
                                                  AND t.table_schema = rc.table_schema
                                                  AND t.table_name = rc.table_name))))
                      OR (pk.kind = 'MATCHED_PRIMARY_KEY'
                          AND EXISTS (SELECT 1 FROM sql_name_matched_key_column n
                                       WHERE n.source_name = x.from_source_name AND n.table_schema = x.from_schema
                                         AND n.table_name = x.from_table
                                         AND n.to_source_name = pk.constraint_source_name
                                         AND n.to_schema = pk.constraint_schema
                                         AND n.to_table = pk.constraint_table))
                    THEN 1 ELSE 0 END) AS candidates
      FROM (
        SELECT k.graph_name, k.coordinate, k.choice, k.bound, k.position,
               fe.source_name, fe.source_line, fe.source_column,
               e.source_name AS element_source_name, e.source_line AS element_line,
               e.source_column AS element_column,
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
         WHERE k.graph_name = ?1 AND k.kind = 'PATH' AND (e.position = 0 OR p.hop IS NOT NULL)
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key_hop h
                            WHERE h.graph_name = k.graph_name AND h.coordinate = k.coordinate
                              AND h.choice = k.choice AND h.bound = k.bound AND h.position = k.position
                              AND h.hop = e.position)
           -- An element naming a key or a table, and nothing that does not resolve: one naming
           -- neither, or what nothing resolves, is the next arm's.
           AND NOT EXISTS (SELECT 1 FROM graphitron_path_element_unresolved r
                    WHERE r.graph_name = e.graph_name AND r.source_name = e.source_name
                      AND r.source_line = e.source_line AND r.source_column = e.source_column)
           AND (EXISTS (SELECT 1 FROM graphitron_path_element_key r
                         WHERE r.graph_name = e.graph_name AND r.source_name = e.source_name
                           AND r.source_line = e.source_line AND r.source_column = e.source_column)
                OR EXISTS (SELECT 1 FROM graphitron_path_element_table r
                            WHERE r.graph_name = e.graph_name AND r.source_name = e.source_name
                              AND r.source_line = e.source_line AND r.source_column = e.source_column))
      ) x
      LEFT JOIN graphitron_path_element_key pk
        ON pk.graph_name = x.graph_name AND pk.source_name = x.element_source_name
       AND pk.source_line = x.element_line AND pk.source_column = x.element_column
      LEFT JOIN sql_referential_constraint rc
        ON rc.source_name = pk.constraint_source_name AND rc.table_schema = pk.constraint_schema
       AND rc.table_name = pk.constraint_table AND rc.constraint_name = pk.constraint_name
      LEFT JOIN graphitron_ast_reference_table_step_entry ts
        ON ts.graph_name = x.graph_name AND ts.source_name = x.element_source_name
       AND ts.source_line = x.element_line AND ts.source_column = x.element_column
     GROUP BY x.graph_name, x.coordinate, x.choice, x.bound, x.position, x.source_name, x.source_line,
              x.source_column, x.element_source_name, x.element_line, x.element_column
  ) a
UNION ALL
-- An element of a sort key's path, reached by the hops before it, naming a key or a table that
-- does not exist, whatever it names beside it, or naming nothing, at the element, as a join path's is. The detail is the name written. One writing a condition is
-- SORT_KEY_PATH_CONDITION's, or CODE_REFERENCE_INCOMPLETE's.
SELECT DISTINCT k.graph_name, e.source_name, e.source_line, e.source_column, 'ELEMENT_UNRESOLVED',
       -- The key where it is misspelled, else the table.
       (SELECT COALESCE(MIN(CASE WHEN n.part = 'KEY' THEN n.spelling END), MIN(n.spelling))
          FROM graphitron_path_element_unresolved n
         WHERE n.graph_name = e.graph_name AND n.source_name = e.source_name
           AND n.source_line = e.source_line AND n.source_column = e.source_column),
       'occurrence-orderings'
  FROM graphitron_occurrence_ordering_key k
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
 WHERE k.graph_name = ?1 AND k.kind = 'PATH'
   AND (e.position = 0
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key_hop p
                    WHERE p.graph_name = k.graph_name AND p.coordinate = k.coordinate
                      AND p.choice = k.choice AND p.bound = k.bound AND p.position = k.position
                      AND p.hop = e.position - 1))
   AND (EXISTS (SELECT 1 FROM graphitron_path_element_unresolved r
                    WHERE r.graph_name = e.graph_name AND r.source_name = e.source_name
                      AND r.source_line = e.source_line AND r.source_column = e.source_column)
        OR NOT EXISTS (SELECT 1 FROM graphitron_path_element_key r
                    WHERE r.graph_name = e.graph_name AND r.source_name = e.source_name
                      AND r.source_line = e.source_line AND r.source_column = e.source_column)
           AND NOT EXISTS (SELECT 1 FROM graphitron_path_element_table r
                    WHERE r.graph_name = e.graph_name AND r.source_name = e.source_name
                      AND r.source_line = e.source_line AND r.source_column = e.source_column))
   AND NOT EXISTS (SELECT 1 FROM graphql_ast_entry ae
                     JOIN graphitron_ast_code_reference_entry c
                       ON c.graph_name = ae.graph_name AND c.source_name = ae.source_name
                      AND c.source_line = ae.source_line AND c.source_column = ae.source_column
                    WHERE ae.graph_name = e.graph_name AND ae.source_name = e.source_name
                      AND ae.parent_line = e.source_line AND ae.parent_column = e.source_column)
UNION ALL
-- A sort key writing a path of no elements, at the fields element writing it: it goes nowhere.
SELECT DISTINCT k.graph_name, fe.source_name, fe.source_line, fe.source_column, 'REFERENCE_PATH_EMPTY',
       CAST(NULL AS VARCHAR), 'occurrence-orderings'
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = k.graph_name AND ra.coordinate = k.choice
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = ra.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
 WHERE k.graph_name = ?1 AND k.kind = 'PATH'
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_reference_element_entry e
                    WHERE e.graph_name = fe.graph_name AND e.source_name = fe.source_name
                      AND e.application_line = fe.source_line AND e.application_column = fe.source_column)
UNION ALL
-- A sort key's whole path landing on a table with no column its name spells.
SELECT DISTINCT k.graph_name, fe.source_name, fe.source_line, fe.source_column, 'SORT_KEY_COLUMN_OFF_PATH',
       l.to_schema || '.' || l.to_table, 'occurrence-orderings'
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_occurrence_ordering_key_landing l
    ON l.graph_name = k.graph_name AND l.coordinate = k.coordinate AND l.choice = k.choice
   AND l.bound = k.bound AND l.position = k.position
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = k.graph_name AND ra.coordinate = k.choice
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = ra.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
 WHERE k.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM sql_column_spelling sp
                    WHERE sp.source_name = l.to_source_name AND sp.table_schema = l.to_schema
                      AND sp.table_name = l.to_table AND sp.spelling_upper = UPPER(fe.name_ref)
                      AND sp.reach = 1)
UNION ALL
-- A key reading no column of the list's own table, through a path, on a root read
-- over several tables its participants are told apart by, at the fields element writing it: the
-- read folds each participant's order into shared slots, one column of that participant's table
-- each, and such a key has no slot. A read whose participants a discriminator tells apart is one
-- table's, and a lookup over several tables is LOOKUP_KEY_ON_UNBOUND_TYPE's. The detail is what the
-- key reads, PATH.
SELECT k.graph_name, fe.source_name, fe.source_line, fe.source_column, 'SORT_KEY_ACROSS_PARTICIPANTS',
       MIN(k.kind), 'occurrence-orderings'
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = k.graph_name AND ra.coordinate = k.choice
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = ra.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
 WHERE k.graph_name = ?1 AND k.kind <> 'COLUMN'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                WHERE p.graph_name = k.graph_name AND p.coordinate = k.coordinate
                  AND p.start = 'ROOT' AND p.kind = 'SELECT')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                  AND x.recognized_by = 'TABLE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                    WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                      AND x.recognized_by = 'DISCRIMINATOR')
 GROUP BY k.graph_name, fe.source_name, fe.source_line, fe.source_column
