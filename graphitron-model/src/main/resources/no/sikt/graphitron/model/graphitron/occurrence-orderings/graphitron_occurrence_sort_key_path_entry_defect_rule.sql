-- Sort key path defect rule: the rows the occurrence-orderings stage writes into graphitron_entry_defect.
-- What a sort key's path cannot state: an element writing a condition, a hop reaching many rows, a key
-- not touching the table the path stands on, and a column the landing table lacks; and a path on a
-- root read over several tables, which has no slot for it. Raised by the
-- occurrence-orderings stage beside its order rule rather than as arms of it, H2 holding a parsed copy
-- of a union at every level of its nesting.
-- A sort key's path element writing a condition: an ordering path follows key joins only.
SELECT DISTINCT r.graph_name, fe.source_name, fe.source_line, fe.source_column, 'SORT_KEY_PATH_CONDITION' AS code,
       CAST(NULL AS VARCHAR) AS detail, 'occurrence-orderings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_order r
  JOIN graphitron_order_sort_key k
    ON k.graph_name = r.graph_name AND k.order_kind = r.order_kind AND k.choice = r.order_choice AND k.read_source_name = r.read_source_name
   AND k.read_schema = r.read_schema AND k.read_table = r.read_table
  -- A LEFT JOIN so the order drives the plan, which an inner join lets H2 reorder into a partition read
  -- (RulePlanGateTest); inner in effect, the fields entry below matching no missing application.
  LEFT JOIN graphitron_directive_application ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name IN ('defaultOrder', 'order') AND ra.ordinal = 0
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = r.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
  JOIN graphitron_ast_reference_element_entry e
    ON e.graph_name = fe.graph_name AND e.source_name = fe.source_name
   AND e.application_line = fe.source_line AND e.application_column = fe.source_column
  JOIN graphitron_ast_reference_condition_step_entry c
    ON c.graph_name = e.graph_name AND c.source_name = e.source_name
   AND c.source_line = e.source_line AND c.source_column = e.source_column
 WHERE r.graph_name = ?1 AND k.kind = 'PATH'
   -- An order reading a function's result, a plural routine write's, which a path leaves; that
   -- refusal is ROUTINE_WRITE_PLURAL_ORDER_NOT_A_COLUMN's, at the field.
   AND NOT EXISTS (SELECT 1 FROM sql_table ft
                   WHERE ft.source_name = r.read_source_name AND ft.table_schema = r.read_schema
                     AND ft.table_name = r.read_table AND ft.table_type = 'FUNCTION')
UNION ALL
-- A hop of a sort key's path reaching many rows of the table it lands on.
SELECT DISTINCT r.graph_name, fe.source_name, fe.source_line, fe.source_column, 'SORT_KEY_PATH_TO_MANY',
       h.constraint_name, 'occurrence-orderings', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_order r
  JOIN graphitron_order_sort_key k
    ON k.graph_name = r.graph_name AND k.order_kind = r.order_kind AND k.choice = r.order_choice AND k.read_source_name = r.read_source_name
   AND k.read_schema = r.read_schema AND k.read_table = r.read_table
  -- A LEFT JOIN so the order drives the plan, which an inner join lets H2 reorder into a partition read
  -- (RulePlanGateTest); inner in effect, the fields entry below matching no missing application.
  LEFT JOIN graphitron_directive_application ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name IN ('defaultOrder', 'order') AND ra.ordinal = 0
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = r.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
  JOIN graphitron_order_sort_key_hop h
    ON h.graph_name = k.graph_name AND h.order_kind = k.order_kind AND h.choice = k.choice AND h.read_source_name = k.read_source_name
   AND h.read_schema = k.read_schema AND h.read_table = k.read_table AND h.position = k.position
 WHERE r.graph_name = ?1 AND NOT h.to_one
UNION ALL
-- A key element of a sort key's path, reached by the hops before it, whose key does not touch the
-- table it stands on.
SELECT DISTINCT r.graph_name, fe.source_name, fe.source_line, fe.source_column, 'SORT_KEY_PATH_UNRESOLVED',
       pek.constraint_name, 'occurrence-orderings', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_order r
  JOIN graphitron_order_sort_key k
    ON k.graph_name = r.graph_name AND k.order_kind = r.order_kind AND k.choice = r.order_choice AND k.read_source_name = r.read_source_name
   AND k.read_schema = r.read_schema AND k.read_table = r.read_table
  -- A LEFT JOIN so the order drives the plan, which an inner join lets H2 reorder into a partition read
  -- (RulePlanGateTest); inner in effect, the fields entry below matching no missing application.
  LEFT JOIN graphitron_directive_application ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name IN ('defaultOrder', 'order') AND ra.ordinal = 0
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
 WHERE r.graph_name = ?1 AND k.kind = 'PATH'
   AND (e.position = 0
        OR EXISTS (SELECT 1 FROM graphitron_order_sort_key_hop p
                    WHERE p.graph_name = k.graph_name AND p.order_kind = k.order_kind AND p.choice = k.choice AND p.read_source_name = k.read_source_name
   AND p.read_schema = k.read_schema AND p.read_table = k.read_table AND p.position = k.position AND p.hop = e.position - 1))
   AND NOT EXISTS (SELECT 1 FROM graphitron_order_sort_key_hop h
                    WHERE h.graph_name = k.graph_name AND h.order_kind = k.order_kind AND h.choice = k.choice AND h.read_source_name = k.read_source_name
   AND h.read_schema = k.read_schema AND h.read_table = k.read_table AND h.position = k.position AND h.hop = e.position)
   -- An order reading a function's result, a plural routine write's, which a path leaves; that
   -- refusal is ROUTINE_WRITE_PLURAL_ORDER_NOT_A_COLUMN's, at the field.
   AND NOT EXISTS (SELECT 1 FROM sql_table ft
                   WHERE ft.source_name = r.read_source_name AND ft.table_schema = r.read_schema
                     AND ft.table_name = r.read_table AND ft.table_type = 'FUNCTION')
UNION ALL
-- A sort key's whole path landing on a table with no column its name spells.
SELECT DISTINCT r.graph_name, fe.source_name, fe.source_line, fe.source_column, 'SORT_KEY_COLUMN_OFF_PATH',
       l.to_schema || '.' || l.to_table, 'occurrence-orderings', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_order r
  JOIN graphitron_order_sort_key k
    ON k.graph_name = r.graph_name AND k.order_kind = r.order_kind AND k.choice = r.order_choice AND k.read_source_name = r.read_source_name
   AND k.read_schema = r.read_schema AND k.read_table = r.read_table
  JOIN graphitron_order_sort_key_landing l
    ON l.graph_name = k.graph_name AND l.order_kind = k.order_kind AND l.choice = k.choice AND l.read_source_name = k.read_source_name
   AND l.read_schema = k.read_schema AND l.read_table = k.read_table AND l.position = k.position AND l.kind = k.kind
  -- A LEFT JOIN so the order drives the plan, which an inner join lets H2 reorder into a partition read
  -- (RulePlanGateTest); inner in effect, the fields entry below matching no missing application.
  LEFT JOIN graphitron_directive_application ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name IN ('defaultOrder', 'order') AND ra.ordinal = 0
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = r.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
 WHERE r.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM sql_column_spelling sp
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
SELECT r.graph_name, fe.source_name, fe.source_line, fe.source_column, 'SORT_KEY_ACROSS_PARTICIPANTS',
       MIN(k.kind), 'occurrence-orderings', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_order r
  JOIN graphitron_order_sort_key k
    ON k.graph_name = r.graph_name AND k.order_kind = r.order_kind AND k.choice = r.order_choice AND k.read_source_name = r.read_source_name
   AND k.read_schema = r.read_schema AND k.read_table = r.read_table
  -- A LEFT JOIN so the order drives the plan, which an inner join lets H2 reorder into a partition read
  -- (RulePlanGateTest); inner in effect, the fields entry below matching no missing application.
  LEFT JOIN graphitron_directive_application ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name IN ('defaultOrder', 'order') AND ra.ordinal = 0
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = r.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
 WHERE r.graph_name = ?1 AND k.kind <> 'COLUMN'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                WHERE p.graph_name = r.graph_name AND p.coordinate = r.coordinate
                  AND p.start = 'ROOT' AND p.kind = 'SELECT')
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                WHERE x.graph_name = r.graph_name AND x.coordinate = r.coordinate
                  AND x.recognized_by = 'TABLE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                    WHERE x.graph_name = r.graph_name AND x.coordinate = r.coordinate
                      AND x.recognized_by = 'DISCRIMINATOR')
 GROUP BY r.graph_name, fe.source_name, fe.source_line, fe.source_column
