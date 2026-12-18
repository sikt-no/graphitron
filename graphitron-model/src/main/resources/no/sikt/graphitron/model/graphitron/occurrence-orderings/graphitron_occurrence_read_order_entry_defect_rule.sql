-- Read order defect rule: the rows the occurrence-orderings stage writes into graphitron_entry_defect.
-- A list or connection whose rows graphitron reads with no order stated for a table they are on, at
-- each such table: read inside its parent's query, by a select of its own at the root or split from
-- its parent, or by a routine read, its rows the routine's result or the table a path from it ends on,
-- one row per keyless participant table where the rows are several types'. A lookup answers in its keys' order, the index each row carries back being what it
-- is scattered by, so it needs no ORDER BY and takes none written (ORDER_ON_LOOKUP, below); a service or a write answers in the order it hands back;
-- a mutation's routine is a write, whose plural order ROUTINE_WRITE_PLURAL_UNORDERED owns. A child
-- handed a record over a keyless table has no key to be re-read by, which is NO_KEY_FROM_PARENT's,
-- so nothing here exempts it. An @orderBy whose input offers no choice is ORDER_INPUT_SHAPE's, not
-- stacked here. An @orderBy argument a client may leave out states no default: where it is left out
-- the rows are read in the default order, so only a non-null one stands in for it (Alf, 2026-11-25).
-- A list-typed one is ORDER_INPUT_LIST's.
-- The default is the table's key, #tableKey: its row key, sql_row_key, or on a table with none every
-- column whose type sorts. A root read of a single catalog table reads that key, but a connection only
-- over a table with a row key, since rows equal on every column would share a cursor; a read below
-- the root reads the primary key alone so far. A routine's own result has no key, so it needs a @defaultOrder.
SELECT DISTINCT t.graph_name, el.source_name, el.source_line, el.source_column, 'LIST_ORDER_UNDETERMINED' AS code,
       t.bound AS detail, 'occurrence-orderings' AS stage
  FROM graphitron_occurrence_binding_table t
  JOIN graphitron_occurrence o
    ON o.graph_name = t.graph_name AND o.coordinate = t.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  LEFT JOIN graphitron_occurrence_producer p ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate
 WHERE t.graph_name = ?1
   -- Not a discriminated participant's detail table: an order is read on the table the participants
   -- share, the page's own, which is where every key it names lives.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = t.graph_name AND dp.coordinate = t.coordinate
                      AND dp.table_source_name = t.table_source_name AND dp.table_schema = t.table_schema
                      AND dp.table_name = t.table_name AND dp.base_name IS NOT NULL
                      AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                               AND dp.base_name = dp.table_name))
   AND EXISTS (SELECT 1 FROM graphitron_field_many m
                WHERE m.graph_name = f.graph_name AND m.type_name = f.type_name AND m.field_name = f.field_name)
   AND (p.kind IS NULL OR p.kind = 'SELECT'
        OR p.kind = 'ROUTINE'
           AND NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                            WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                              AND ro.operation = 'MUTATION'))
   AND NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                    WHERE pk.source_name = t.table_source_name AND pk.table_schema = t.table_schema
                      AND pk.table_name = t.table_name)
   -- Not a root read of one catalog table whose key the store states, a connection's identifying the
   -- row; a keyless participant of a read over several tables has no key to line up with the others'.
   AND NOT (p.start IS NOT DISTINCT FROM 'ROOT'
            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table ot
                             WHERE ot.graph_name = t.graph_name AND ot.coordinate = t.coordinate
                               AND ot.bound <> t.bound
                               AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                                                WHERE dp.graph_name = ot.graph_name AND dp.coordinate = ot.coordinate
                                                  AND dp.table_source_name = ot.table_source_name AND dp.table_schema = ot.table_schema
                                                  AND dp.table_name = ot.table_name AND dp.base_name IS NOT NULL
                                                  AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                                                           AND dp.base_name = dp.table_name)))
            AND EXISTS (SELECT 1 FROM sql_table st
                         WHERE st.source_name = t.table_source_name AND st.table_schema = t.table_schema
                           AND st.table_name = t.table_name AND st.table_type <> 'FUNCTION')
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_choice tc
                          JOIN graphitron_occurrence_ordering_key tk
                            ON tk.graph_name = tc.graph_name AND tk.coordinate = tc.coordinate
                           AND tk.choice = tc.choice AND tk.bound = t.bound
                         WHERE tc.graph_name = o.graph_name AND tc.coordinate = o.coordinate
                           AND tc.kind = 'TABLE_KEY')
            AND (NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_connection pc
                              WHERE pc.graph_name = o.graph_name AND pc.coordinate = o.coordinate)
                 OR EXISTS (SELECT 1 FROM sql_row_key rk
                             WHERE rk.source_name = t.table_source_name AND rk.table_schema = t.table_schema
                               AND rk.table_name = t.table_name)))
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
-- position, so each position takes one type, though the columns' names may differ. A choice is
-- written once and read on each participant's table, so it reads the primary key on every one or on
-- none; one that does is the keys', not compared here. Each participant's
-- whole primary key follows the written keys (Alf, 2026-11-28), and those keys are compared by
-- PARTICIPANT_KEYS_DIFFER_IN_ARITY and PARTICIPANT_KEYS_DIFFER_IN_TYPE, so the completed keys line up
-- wherever both pass.
SELECT DISTINCT c.graph_name, ra.source_name, ra.source_line, ra.source_column, 'ORDER_POSITIONS_DISAGREE',
       c.coordinate, 'occurrence-orderings'
  FROM graphitron_occurrence_ordering_choice c
  JOIN graphitron_directive_application_authored ra
    ON ra.graph_name = c.graph_name AND ra.coordinate = c.choice
   AND ra.directive_name IN ('defaultOrder', 'order', 'index')
  LEFT JOIN graphitron_ast_order_entry oe
    ON oe.graph_name = ra.graph_name AND oe.source_name = ra.source_name
   AND oe.source_line = ra.source_line AND oe.source_column = ra.source_column
  JOIN graphitron_occurrence_binding_table r ON r.graph_name = c.graph_name AND r.coordinate = c.coordinate
  JOIN graphitron_occurrence_binding_table s
    ON s.graph_name = r.graph_name AND s.coordinate = r.coordinate AND s.bound <> r.bound
 WHERE c.graph_name = ?1 AND c.kind <> 'TABLE_KEY'
   -- Not a discriminated participant's detail table: an order is read on the table the participants
   -- share, the page's own, which is where every key it names lives.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = r.graph_name AND dp.coordinate = r.coordinate
                      AND dp.table_source_name = r.table_source_name AND dp.table_schema = r.table_schema
                      AND dp.table_name = r.table_name AND dp.base_name IS NOT NULL
                      AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                               AND dp.base_name = dp.table_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant dp
                    WHERE dp.graph_name = s.graph_name AND dp.coordinate = s.coordinate
                      AND dp.table_source_name = s.table_source_name AND dp.table_schema = s.table_schema
                      AND dp.table_name = s.table_name AND dp.base_name IS NOT NULL
                      AND NOT (dp.base_source_name = dp.table_source_name AND dp.base_schema = dp.table_schema
                               AND dp.base_name = dp.table_name))
   AND (ra.directive_name <> 'index'
        OR NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                        WHERE d.graph_name = ra.graph_name AND d.coordinate = ra.coordinate
                          AND d.directive_name = 'order'))
   AND (oe.surface IS NULL OR oe.surface <> 'PRIMARY_KEY')
   AND ((SELECT COUNT(*) FROM graphitron_occurrence_ordering_key k
          WHERE k.graph_name = c.graph_name AND k.coordinate = c.coordinate AND k.choice = c.choice
            AND k.bound = r.bound)
        <> (SELECT COUNT(*) FROM graphitron_occurrence_ordering_key k
             WHERE k.graph_name = c.graph_name AND k.coordinate = c.coordinate AND k.choice = c.choice
               AND k.bound = s.bound)
     OR EXISTS (SELECT 1 FROM graphitron_occurrence_ordering_key_column a
                  JOIN sql_column ca
                    ON ca.source_name = a.table_source_name AND ca.table_schema = a.table_schema
                   AND ca.table_name = a.table_name AND ca.column_name = a.column_name
                  JOIN graphitron_occurrence_ordering_key_column b
                    ON b.graph_name = a.graph_name AND b.coordinate = a.coordinate AND b.choice = a.choice
                   AND b.bound = s.bound AND b.position = a.position
                  JOIN sql_column cb
                    ON cb.source_name = b.table_source_name AND cb.table_schema = b.table_schema
                   AND cb.table_name = b.table_name AND cb.column_name = b.column_name
                 WHERE a.graph_name = c.graph_name AND a.coordinate = c.coordinate AND a.choice = c.choice
                   AND a.bound = r.bound
                   AND (ca.database_type IS DISTINCT FROM cb.database_type
                        OR ca.binding_type IS DISTINCT FROM cb.binding_type)))
UNION ALL
-- A field below the root returning one object, looked up by keys covering no identifying key of its
-- table, its keys' columns direct, a node id's own or carried back: several rows could match.
SELECT DISTINCT lk.graph_name, da.source_name, da.source_line, da.source_column, 'LOOKUP_KEY_NOT_IDENTIFYING',
       lk.bound, 'occurrence-orderings'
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
UNION ALL
-- A @defaultOrder on a field taking a @lookupKey argument, at the root or below it, at the directive:
-- a lookup answers one position per key in its keys' order, so a written order states nothing it
-- keeps. The detail names the directive.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column, 'ORDER_ON_LOOKUP',
       da.directive_name, 'occurrence-orderings'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_field f ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'defaultOrder'
   AND EXISTS (SELECT 1 FROM graphitron_argument a
                 JOIN graphql_directive_application lk
                   ON lk.graph_name = a.graph_name AND lk.coordinate = a.coordinate
                  AND lk.directive_name = 'lookupKey'
                WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name AND a.field_name = f.field_name)
UNION ALL
-- An @orderBy argument beside a @lookupKey argument, at the @orderBy, for the same reason.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column, 'ORDER_ON_LOOKUP',
       da.directive_name, 'occurrence-orderings'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_argument oa ON oa.graph_name = da.graph_name AND oa.coordinate = da.coordinate
 WHERE da.graph_name = ?1 AND da.directive_name = 'orderBy'
   AND EXISTS (SELECT 1 FROM graphitron_argument a
                 JOIN graphql_directive_application lk
                   ON lk.graph_name = a.graph_name AND lk.coordinate = a.coordinate
                  AND lk.directive_name = 'lookupKey'
                WHERE a.graph_name = oa.graph_name AND a.type_name = oa.type_name AND a.field_name = oa.field_name)
