-- Sort key hop rule: the rows the occurrence-orderings stage writes into graphitron_order_sort_key_hop.
-- One hop of a sort key's path: the key its element names, joined from the table the hop before it
-- landed on, or at the first from the table the order reads. The hop runs the way the key points where
-- it leaves the table holding the key, against it where it leaves the table the key references, and
-- reaches one row as sql_referential_constraint_reach states the key does ridden that way. Its rows are
-- written a hop at a time, the rule reading the hop before from the table it feeds. An element naming a
-- table and no key is no hop here, until its key is inferred at the element. A run states the hop ?3.
SELECT x.graph_name, x.order_kind, x.choice, x.read_source_name, x.read_schema, x.read_table, x.position, x.hop,
       rc.source_name AS constraint_source_name, rc.table_schema AS constraint_schema,
       rc.table_name AS constraint_table, rc.constraint_name,
       CASE WHEN x.forward THEN 'FORWARD' ELSE 'BACKWARD' END AS direction,
       x.from_source_name, x.from_schema, x.from_table,
       CASE WHEN x.forward THEN rc.referenced_source_name ELSE rc.source_name END AS to_source_name,
       CASE WHEN x.forward THEN rc.referenced_schema ELSE rc.table_schema END AS to_schema,
       CASE WHEN x.forward THEN rc.referenced_table ELSE rc.table_name END AS to_table,
       rr.to_one, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (
    SELECT k.graph_name, k.order_kind, k.choice, k.read_source_name, k.read_schema, k.read_table, k.position, e.position AS hop,
           pek.constraint_source_name, pek.constraint_schema, pek.constraint_table, pek.constraint_name,
           CASE WHEN e.position = 0 THEN r.read_source_name ELSE p.to_source_name END AS from_source_name,
           CASE WHEN e.position = 0 THEN r.read_schema ELSE p.to_schema END AS from_schema,
           CASE WHEN e.position = 0 THEN r.read_table ELSE p.to_table END AS from_table,
           CASE WHEN e.position = 0 THEN r.read_source_name = pek.constraint_source_name
                 AND r.read_schema = pek.constraint_schema AND r.read_table = pek.constraint_table
                ELSE p.to_source_name = pek.constraint_source_name AND p.to_schema = pek.constraint_schema
                 AND p.to_table = pek.constraint_table END AS forward
  FROM graphitron_order_sort_key k
  JOIN graphitron_order r
    ON r.graph_name = k.graph_name AND r.order_kind = k.order_kind AND r.choice = k.choice AND r.read_source_name = k.read_source_name
   AND r.read_schema = k.read_schema AND r.read_table = k.read_table
  JOIN graphitron_directive_application ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name = r.application_directive AND ra.ordinal = r.application_ordinal
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = r.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
      JOIN graphitron_ast_reference_element_entry e
        ON e.graph_name = fe.graph_name AND e.source_name = fe.source_name
       AND e.application_line = fe.source_line AND e.application_column = fe.source_column
      JOIN graphitron_path_element_key pek
        ON pek.graph_name = e.graph_name AND pek.source_name = e.source_name
       AND pek.source_line = e.source_line AND pek.source_column = e.source_column
      LEFT JOIN graphitron_order_sort_key_hop p
        ON p.graph_name = k.graph_name AND p.order_kind = k.order_kind AND p.choice = k.choice AND p.read_source_name = k.read_source_name
   AND p.read_schema = k.read_schema AND p.read_table = k.read_table AND p.position = k.position AND p.hop = e.position - 1
     WHERE k.graph_name = ?1 AND e.position = ?3 AND k.kind = 'PATH' AND (e.position = 0 OR p.hop IS NOT NULL)
       -- An order reading a function's result, a plural routine write's, which a path leaves; that
       -- refusal is ROUTINE_WRITE_PLURAL_ORDER_NOT_A_COLUMN's, at the field.
       AND NOT EXISTS (SELECT 1 FROM sql_table ft
                        WHERE ft.source_name = r.read_source_name AND ft.table_schema = r.read_schema
                          AND ft.table_name = r.read_table AND ft.table_type = 'FUNCTION')
       -- An element whose name meets one key, an ambiguous one being the element's own defect.
       AND NOT EXISTS (SELECT 1 FROM graphitron_path_element_key o
                        WHERE o.graph_name = pek.graph_name AND o.source_name = pek.source_name
                          AND o.source_line = pek.source_line AND o.source_column = pek.source_column
                          AND (o.constraint_source_name, o.constraint_schema, o.constraint_table,
                               o.constraint_name)
                              <> (pek.constraint_source_name, pek.constraint_schema, pek.constraint_table,
                                  pek.constraint_name))
  ) x
  JOIN sql_referential_constraint rc
    ON rc.source_name = x.constraint_source_name AND rc.table_schema = x.constraint_schema
   AND rc.table_name = x.constraint_table AND rc.constraint_name = x.constraint_name
  JOIN sql_referential_constraint_reach rr
    ON rr.source_name = rc.source_name AND rr.table_schema = rc.table_schema
   AND rr.table_name = rc.table_name AND rr.constraint_name = rc.constraint_name
   AND rr.direction = CASE WHEN x.forward THEN 'FORWARD' ELSE 'BACKWARD' END
 -- The key touches the table the hop stands on.
 WHERE x.forward
    OR (rc.referenced_source_name = x.from_source_name AND rc.referenced_schema = x.from_schema
        AND rc.referenced_table = x.from_table)
