-- Read order defect rule: the rows the occurrence-orderings stage writes into graphitron_entry_defect.
-- A list or connection whose rows graphitron reads with no order stated for a table they are on, at
-- each such table: read inside its parent's query, by a select of its own at the root or split from
-- its parent, or as a routine's result, one row per keyless participant table where the rows are
-- several types'. A lookup answers in its keys' order, the index each row carries back being what it
-- is scattered by, so it needs no ORDER BY; a service or a write answers in the order it hands back;
-- a mutation's routine is a write, whose plural order ROUTINE_WRITE_PLURAL_UNORDERED owns. A child
-- handed a record over a keyless table has no key to be re-read by, which is NO_KEY_FROM_PARENT's,
-- so nothing here exempts it. An @orderBy whose input offers no choice is ORDER_INPUT_SHAPE's, not
-- stacked here. An @orderBy argument a client may leave out states no default: where it is left out
-- the rows are read in the default order, so only a non-null one stands in for it (Alf, 2026-11-25).
-- A list-typed one is ORDER_INPUT_LIST's.
-- The default is the primary key of the table the rows are read on; a routine's result has none
-- unless its type is bound to a table by its own @table, so it needs a @defaultOrder.
SELECT DISTINCT t.graph_name, el.source_name, el.source_line, el.source_column, 'LIST_ORDER_UNDETERMINED' AS code,
       t.bound AS detail, 'occurrence-orderings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_binding_table t
  JOIN graphitron_occurrence o
    ON o.graph_name = t.graph_name AND o.coordinate = t.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  LEFT JOIN graphitron_occurrence_producer p ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate
 WHERE t.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_field_many m
                WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
   AND (p.kind IS NULL OR p.kind = 'SELECT'
        OR p.kind = 'ROUTINE'
           AND EXISTS (SELECT 1 FROM graphitron_routine_result rr
                        WHERE rr.graph_name = f.graph_name AND rr.type_name = f.type_name
                          AND rr.field_name = f.field_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_order r
                    WHERE r.graph_name = t.graph_name AND r.coordinate = t.coordinate AND r.bound = t.bound
                      AND r.kind = 'DEFAULT')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name = 'defaultOrder')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence k
                     JOIN graphql_directive_application ob
                       ON ob.graph_name = k.graph_name AND ob.coordinate = k.element_coordinate
                      AND ob.directive_name = 'orderBy'
                     JOIN graphitron_argument a
                       ON a.graph_name = k.graph_name AND a.coordinate = k.element_coordinate AND a.non_null
                    WHERE k.graph_name = o.graph_name AND k.parent_coordinate = o.coordinate
                      AND k.kind = 'FIELD_ARGUMENT')
UNION ALL
-- An order over a read whose rows are several tables', the participants' sort keys differing in count,
-- or at one position in the column's database or bound Java type: the branches sort together by
-- position, so each position takes one type, though the columns' names may differ. An order that is
-- each participant's own primary key on every one is the keys', not compared here. Each participant's
-- whole primary key follows the written keys (Alf, 2026-11-28), and those keys are compared by
-- PARTICIPANT_KEYS_DIFFER_IN_ARITY and PARTICIPANT_KEYS_DIFFER_IN_TYPE, so the completed keys line up
-- wherever both pass.
SELECT DISTINCT r.graph_name, ra.source_name, ra.source_line, ra.source_column, 'ORDER_POSITIONS_DISAGREE',
       r.coordinate, 'occurrence-orderings', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_order r
  JOIN graphitron_order gor
    ON gor.graph_name = r.graph_name AND gor.order_kind = r.order_kind AND gor.choice = r.order_choice
   AND gor.read_source_name = r.read_source_name AND gor.read_schema = r.read_schema
   AND gor.read_table = r.read_table
  JOIN graphitron_directive_application ra
    ON ra.graph_name = r.graph_name AND ra.coordinate = gor.choice
   AND ra.directive_name = gor.application_directive AND ra.ordinal = gor.application_ordinal
  JOIN graphitron_occurrence_order s
    ON s.graph_name = r.graph_name AND s.coordinate = r.coordinate AND s.order_kind = r.order_kind AND s.choice = r.choice
   AND s.bound <> r.bound
  -- What each participant's order sorts by, the order's own.
  JOIN graphitron_order ro
    ON ro.graph_name = r.graph_name AND ro.order_kind = r.order_kind AND ro.choice = r.order_choice AND ro.read_source_name = r.read_source_name
   AND ro.read_schema = r.read_schema AND ro.read_table = r.read_table
  JOIN graphitron_order so
    ON so.graph_name = s.graph_name AND so.order_kind = s.order_kind AND so.choice = s.order_choice AND so.read_source_name = s.read_source_name
   AND so.read_schema = s.read_schema AND so.read_table = s.read_table
 WHERE r.graph_name = ?1 AND (ro.surface <> 'PRIMARY_KEY' OR so.surface <> 'PRIMARY_KEY')
   AND ((SELECT COUNT(*) FROM graphitron_order_sort_key k
          WHERE k.graph_name = r.graph_name AND k.order_kind = r.order_kind AND k.choice = r.order_choice AND k.read_source_name = r.read_source_name
   AND k.read_schema = r.read_schema AND k.read_table = r.read_table)
        <> (SELECT COUNT(*) FROM graphitron_order_sort_key k
             WHERE k.graph_name = s.graph_name AND k.order_kind = s.order_kind AND k.choice = s.order_choice AND k.read_source_name = s.read_source_name
   AND k.read_schema = s.read_schema AND k.read_table = s.read_table)
     OR EXISTS (SELECT 1 FROM graphitron_order_sort_key_column a
                  JOIN sql_column ca
                    ON ca.source_name = a.table_source_name AND ca.table_schema = a.table_schema
                   AND ca.table_name = a.table_name AND ca.column_name = a.column_name
                  JOIN graphitron_order_sort_key_column b
                    ON b.graph_name = s.graph_name AND b.order_kind = s.order_kind AND b.choice = s.order_choice
                   AND b.read_source_name = s.read_source_name AND b.read_schema = s.read_schema
                   AND b.read_table = s.read_table AND b.position = a.position
                  JOIN sql_column cb
                    ON cb.source_name = b.table_source_name AND cb.table_schema = b.table_schema
                   AND cb.table_name = b.table_name AND cb.column_name = b.column_name
                 WHERE a.graph_name = r.graph_name AND a.order_kind = r.order_kind AND a.choice = r.order_choice AND a.read_source_name = r.read_source_name
   AND a.read_schema = r.read_schema AND a.read_table = r.read_table
                   AND (ca.database_type IS DISTINCT FROM cb.database_type
                        OR ca.binding_type IS DISTINCT FROM cb.binding_type)))
UNION ALL
-- A field below the root returning one object, looked up by keys covering no identifying key of its
-- table, its keys' columns direct, a node id's own or carried back: several rows could match.
SELECT DISTINCT lk.graph_name, da.source_name, da.source_line, da.source_column, 'LOOKUP_KEY_NOT_IDENTIFYING',
       lk.bound, 'occurrence-orderings', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_lookup_key lk
  JOIN graphitron_occurrence o ON o.graph_name = lk.graph_name AND o.coordinate = lk.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_occurrence ao
    ON ao.graph_name = lk.graph_name AND ao.parent_coordinate = lk.coordinate AND ao.kind = 'FIELD_ARGUMENT'
  JOIN graphql_directive_application da
    ON da.graph_name = ao.graph_name AND da.coordinate = ao.element_coordinate AND da.directive_name = 'lookupKey'
 WHERE lk.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                    WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field_many m
                    WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_identifying_key_column ik
                    WHERE ik.graph_name = lk.graph_name AND ik.coordinate = lk.coordinate AND ik.bound = lk.bound
                      AND NOT EXISTS (
                        SELECT 1 FROM graphitron_occurrence_identifying_key_column ic
                         WHERE ic.graph_name = ik.graph_name AND ic.coordinate = ik.coordinate
                           AND ic.bound = ik.bound AND ic.rank = ik.rank
                           AND NOT EXISTS (
                             SELECT 1 FROM graphitron_occurrence_lookup_key k
                              WHERE k.graph_name = lk.graph_name AND k.coordinate = lk.coordinate
                                AND k.bound = lk.bound
                                AND (EXISTS (SELECT 1 FROM graphitron_occurrence_column kc
                                              WHERE k.key_kind = 'COLUMN' AND kc.graph_name = k.graph_name
                                                AND kc.coordinate = k.key_coordinate AND kc.bound = k.key_bound
                                                AND kc.table_source_name = ic.table_source_name
                                                AND kc.table_schema = ic.table_schema
                                                AND kc.table_name = ic.table_name
                                                AND kc.column_name = ic.column_name)
                                  OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id kn
                                              WHERE k.key_kind = 'NODE_ID' AND k.key_bound = k.bound
                                                AND kn.graph_name = k.graph_name
                                                AND kn.coordinate = k.key_coordinate AND kn.bound = k.key_bound
                                                AND kn.table_source_name = ic.table_source_name
                                                AND kn.table_schema = ic.table_schema
                                                AND kn.table_name = ic.table_name
                                                AND kn.column_name = ic.column_name)
                                  OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried kr
                                              WHERE k.key_kind = 'NODE_ID' AND kr.graph_name = k.graph_name
                                                AND kr.coordinate = k.key_coordinate AND kr.bound = k.key_bound
                                                AND kr.table_source_name = ic.table_source_name
                                                AND kr.table_schema = ic.table_schema
                                                AND kr.table_name = ic.table_name
                                                AND kr.column_name = ic.column_name)))))
