-- Ordering defect rule: the rows the occurrence-orderings stage writes into graphitron_entry_defect.
-- What an ordering cannot state: a primary key, an index or a column the table does not have; an @orderBy argument whose type is no order input, so it offers no
-- choice, or is a list, which composes choices; a value of an @orderBy argument's sort enum with no @order; a client choice on a list read
-- inline in its parent's statement, which is not generated yet; such a list, over a table with no
-- primary key, with no order written at all; and an order over several tables' rows whose tables'
-- keys do not line up by position.
-- Each arm here reports at the written application, one row however many occurrences or tables read
-- it: a choice's application is the one at the coordinate it is spelled by, a @defaultOrder or @order,
-- or the deprecated @index on a value carrying no @order, and its surface the one the decode read. A
-- plural routine write's order is the write order rule's beside it.
-- A primary key a table a choice is read on lacks, for an application written primaryKey: true.
SELECT DISTINCT c.graph_name, ra.source_name, ra.source_line, ra.source_column, 'ORDER_PRIMARY_KEY_MISSING' AS code,
       bt.table_schema || '.' || bt.table_name AS detail, 'occurrence-orderings' AS stage
  FROM graphitron_occurrence_ordering_choice c
  JOIN graphitron_occurrence_binding_table bt ON bt.graph_name = c.graph_name AND bt.coordinate = c.coordinate
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = c.graph_name AND ra.coordinate = c.choice
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = ra.graph_name AND oe.source_name = ra.source_name
   AND oe.source_line = ra.source_line AND oe.source_column = ra.source_column
 WHERE c.graph_name = ?1 AND c.kind <> 'TABLE_KEY' AND oe.surface = 'PRIMARY_KEY'
   -- Not a discriminated participant's detail table: an order is read on the table the participants
   -- share, the page's own, which is where every key it names lives.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = bt.graph_name AND dp.coordinate = bt.coordinate
                      AND dp.table_source_name = bt.table_source_name AND dp.table_schema = bt.table_schema
                      AND dp.table_name = bt.table_name AND dp.base_name IS NOT NULL
                      AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                               AND dp.base_name = dp.table_name))
   AND NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                    WHERE pk.source_name = bt.table_source_name AND pk.table_schema = bt.table_schema
                      AND pk.table_name = bt.table_name)
UNION ALL
-- An index a table a choice is read on does not have: no ordering index stands for the choice there.
SELECT DISTINCT c.graph_name, ra.source_name, ra.source_line, ra.source_column, 'ELEMENT_UNRESOLVED',
       COALESCE(oe.index_ref, ie.index_ref), 'occurrence-orderings'
  FROM graphitron_occurrence_ordering_choice c
  JOIN graphitron_occurrence_binding_table bt ON bt.graph_name = c.graph_name AND bt.coordinate = c.coordinate
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = c.graph_name AND ra.coordinate = c.choice
   AND ra.directive_name IN ('defaultOrder', 'order', 'index')
  LEFT JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = ra.graph_name AND oe.source_name = ra.source_name
   AND oe.source_line = ra.source_line AND oe.source_column = ra.source_column
  LEFT JOIN graphitron_ast_index_entry ie
    ON ie.graph_name = ra.graph_name AND ie.source_name = ra.source_name
   AND ie.source_line = ra.source_line AND ie.source_column = ra.source_column
 WHERE c.graph_name = ?1 AND c.kind <> 'TABLE_KEY'
   AND (oe.surface = 'INDEX' OR ie.graph_name IS NOT NULL)
   AND (ra.directive_name <> 'index'
        OR NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                        WHERE d.graph_name = ra.graph_name AND d.coordinate = ra.coordinate
                          AND d.directive_name = 'order'))
   -- Not a discriminated participant's detail table: an order is read on the table the participants
   -- share, the page's own, which is where every key it names lives.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = bt.graph_name AND dp.coordinate = bt.coordinate
                      AND dp.table_source_name = bt.table_source_name AND dp.table_schema = bt.table_schema
                      AND dp.table_name = bt.table_name AND dp.base_name IS NOT NULL
                      AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                               AND dp.base_name = dp.table_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_index x
                    WHERE x.graph_name = c.graph_name AND x.coordinate = c.coordinate
                      AND x.choice = c.choice AND x.bound = bt.bound)
UNION ALL
-- A written element naming a column the table it is read on does not have: its key has no column.
SELECT DISTINCT k.graph_name, fe.source_name, fe.source_line, fe.source_column, 'COLUMN_UNRESOLVED',
       fe.name_ref, 'occurrence-orderings'
  FROM graphitron_occurrence_ordering_key k
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = k.graph_name AND ra.coordinate = k.choice
   AND ra.directive_name IN ('defaultOrder', 'order')
  JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = ra.graph_name AND oe.source_name = ra.source_name
   AND oe.source_line = ra.source_line AND oe.source_column = ra.source_column
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = ra.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
 WHERE k.graph_name = ?1 AND k.kind = 'COLUMN' AND oe.surface = 'FIELDS'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key_column kc
                    WHERE kc.graph_name = k.graph_name AND kc.coordinate = k.coordinate
                      AND kc.choice = k.choice AND kc.bound = k.bound AND kc.position = k.position)
UNION ALL
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column, 'ORDER_INPUT_SHAPE',
       a.named_type, 'occurrence-orderings'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_argument a ON a.graph_name = da.graph_name AND a.coordinate = da.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'orderBy'
   AND NOT EXISTS (SELECT 1 FROM graphitron_order_input oi
                    WHERE oi.graph_name = a.graph_name AND oi.type_name = a.named_type)
UNION ALL
-- An @orderBy argument typed as a list, which composes the client's choices: a combination is itself
-- an order, so the schema names it once as its own value of the sort enum.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column, 'ORDER_INPUT_LIST',
       a.named_type, 'occurrence-orderings'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_argument a ON a.graph_name = da.graph_name AND a.coordinate = da.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'orderBy' AND a.is_list
UNION ALL
SELECT DISTINCT oi.graph_name, el.source_name, el.source_line, el.source_column, 'ORDER_VALUE_UNORDERED',
       CAST(NULL AS VARCHAR), 'occurrence-orderings'
  FROM graphitron_order_input oi
  JOIN graphitron_field s
    ON s.graph_name = oi.graph_name AND s.type_name = oi.type_name AND s.field_name = oi.sort_field_name
  JOIN graphitron_enum_value ev ON ev.graph_name = s.graph_name AND ev.type_name = s.named_type
  JOIN graphql_ast_element_entry el ON el.graph_name = ev.graph_name AND el.coordinate = ev.coordinate
 WHERE oi.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphql_directive_application w
                    WHERE w.graph_name = ev.graph_name AND w.coordinate = ev.coordinate
                      AND w.directive_name IN ('order', 'index'))
UNION ALL
-- A client choice offered on a list no select of its own reads.
SELECT DISTINCT c.graph_name, da.source_name, da.source_line, da.source_column, 'ORDER_CHOICE_ON_INLINE_LIST',
       CAST(NULL AS VARCHAR), 'occurrence-orderings'
  FROM graphitron_occurrence_ordering_choice c
  JOIN graphitron_occurrence k
    ON k.graph_name = c.graph_name AND k.parent_coordinate = c.coordinate AND k.kind = 'FIELD_ARGUMENT'
  JOIN graphql_directive_application da
    ON da.graph_name = k.graph_name AND da.coordinate = k.element_coordinate AND da.directive_name = 'orderBy'
 WHERE c.graph_name = ?1 AND c.kind = 'ENUM_VALUE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = c.graph_name AND p.coordinate = c.coordinate)
