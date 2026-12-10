-- Ordering defect rule: the rows the occurrence-orderings stage writes into graphitron_entry_defect.
-- What an ordering cannot state: a primary key, an index or a column the table does not have; an @orderBy argument whose type is no order input, so it offers no
-- choice, or is a list, which composes choices; a value of an @orderBy argument's sort enum with no @order; a client choice on a list read
-- inline in its parent's statement, which is not generated yet; such a list, over a table with no
-- primary key, with no order written at all; and an order over several tables' rows whose tables'
-- keys do not line up by position.
-- Each arm here reports at the written order, so it reads graphitron_order, one row however many
-- occurrences read it, and leaves a plural routine write's order to the write order rule beside it.
-- A primary key the table a read's order reads lacks.
SELECT DISTINCT r.graph_name, ra.source_name, ra.source_line, ra.source_column, 'ORDER_PRIMARY_KEY_MISSING' AS code,
       r.read_schema || '.' || r.read_table AS detail, 'occurrence-orderings' AS stage
  FROM graphitron_order r
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name = r.application_directive AND ra.ordinal = r.application_ordinal
 WHERE r.graph_name = ?1 AND r.surface = 'PRIMARY_KEY'
   AND NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                    WHERE pk.source_name = r.read_source_name AND pk.table_schema = r.read_schema
                      AND pk.table_name = r.read_table)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_input_order io
                     JOIN graphitron_occurrence o ON o.graph_name = io.graph_name AND o.coordinate = io.coordinate
                     JOIN graphitron_occurrence_producer_routine pr
                       ON pr.graph_name = io.graph_name AND pr.coordinate = io.coordinate
                    WHERE io.graph_name = r.graph_name AND io.declared_by = 'WRITE_SHAPE'
                      AND o.element_coordinate = r.choice AND pr.routine_source_name = r.read_source_name
                      AND pr.table_schema = r.read_schema AND pr.routine_name = r.read_table)
UNION ALL
SELECT DISTINCT r.graph_name, ra.source_name, ra.source_line, ra.source_column, 'ELEMENT_UNRESOLVED',
       COALESCE(oe.index_ref, ie.index_ref), 'occurrence-orderings'
  FROM graphitron_order r
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name = r.application_directive AND ra.ordinal = r.application_ordinal
  LEFT JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = r.graph_name AND oe.source_name = ra.source_name
   AND oe.source_line = ra.source_line AND oe.source_column = ra.source_column
  LEFT JOIN graphitron_ast_index_entry ie
    ON ie.graph_name = r.graph_name AND ie.source_name = ra.source_name
   AND ie.source_line = ra.source_line AND ie.source_column = ra.source_column
 WHERE r.graph_name = ?1 AND r.surface = 'INDEX'
   AND NOT EXISTS (SELECT 1 FROM graphitron_order_index oi
                    WHERE oi.graph_name = r.graph_name AND oi.order_kind = r.order_kind AND oi.choice = r.choice AND oi.read_source_name = r.read_source_name
   AND oi.read_schema = r.read_schema AND oi.read_table = r.read_table)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_input_order io
                     JOIN graphitron_occurrence o ON o.graph_name = io.graph_name AND o.coordinate = io.coordinate
                     JOIN graphitron_occurrence_producer_routine pr
                       ON pr.graph_name = io.graph_name AND pr.coordinate = io.coordinate
                    WHERE io.graph_name = r.graph_name AND io.declared_by = 'WRITE_SHAPE'
                      AND o.element_coordinate = r.choice AND pr.routine_source_name = r.read_source_name
                      AND pr.table_schema = r.read_schema AND pr.routine_name = r.read_table)
UNION ALL
SELECT DISTINCT k.graph_name, fe.source_name, fe.source_line, fe.source_column, 'COLUMN_UNRESOLVED',
       fe.name_ref, 'occurrence-orderings'
  FROM graphitron_order_sort_key k
  JOIN graphitron_order r
    ON r.graph_name = k.graph_name AND r.order_kind = k.order_kind AND r.choice = k.choice AND r.read_source_name = k.read_source_name
   AND r.read_schema = k.read_schema AND r.read_table = k.read_table
  LEFT JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = r.choice
   AND ra.directive_name = r.application_directive AND ra.ordinal = r.application_ordinal
  JOIN graphitron_ast_order_field_entry fe
    ON fe.graph_name = r.graph_name AND fe.source_name = ra.source_name
   AND fe.application_line = ra.source_line AND fe.application_column = ra.source_column
   AND fe.position = k.position
 WHERE k.graph_name = ?1 AND k.kind = 'COLUMN' AND r.surface = 'FIELDS'
   AND NOT EXISTS (SELECT 1 FROM graphitron_order_sort_key_column c
                    WHERE c.graph_name = k.graph_name AND c.order_kind = k.order_kind AND c.choice = k.choice AND c.read_source_name = k.read_source_name
   AND c.read_schema = k.read_schema AND c.read_table = k.read_table AND c.position = k.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_input_order io
                     JOIN graphitron_occurrence o ON o.graph_name = io.graph_name AND o.coordinate = io.coordinate
                     JOIN graphitron_occurrence_producer_routine pr
                       ON pr.graph_name = io.graph_name AND pr.coordinate = io.coordinate
                    WHERE io.graph_name = r.graph_name AND io.declared_by = 'WRITE_SHAPE'
                      AND o.element_coordinate = r.choice AND pr.routine_source_name = r.read_source_name
                      AND pr.table_schema = r.read_schema AND pr.routine_name = r.read_table)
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
SELECT DISTINCT r.graph_name, da.source_name, da.source_line, da.source_column, 'ORDER_CHOICE_ON_INLINE_LIST',
       CAST(NULL AS VARCHAR), 'occurrence-orderings'
  FROM graphitron_occurrence_order r
  JOIN graphitron_order gor
    ON gor.graph_name = r.graph_name AND gor.order_kind = r.order_kind AND gor.choice = r.order_choice
   AND gor.read_source_name = r.read_source_name AND gor.read_schema = r.read_schema
   AND gor.read_table = r.read_table
  LEFT JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = gor.choice
   AND ra.directive_name = gor.application_directive AND ra.ordinal = gor.application_ordinal
  JOIN graphitron_occurrence k
    ON k.graph_name = r.graph_name AND k.parent_coordinate = r.coordinate AND k.kind = 'FIELD_ARGUMENT'
  JOIN graphql_directive_application da
    ON da.graph_name = k.graph_name AND da.coordinate = k.element_coordinate AND da.directive_name = 'orderBy'
 WHERE r.graph_name = ?1 AND r.kind = 'CHOICE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = r.graph_name AND p.coordinate = r.coordinate)
