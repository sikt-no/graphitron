-- Lookup key defect rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_entry_defect.
-- What a @lookupKey the keys above cannot state, at the application: a node id of a node on another
-- table than the list reads, as the argument itself, or as a field of the input object it takes whose
-- path's one foreign key does not carry every key position back to the list's table, either narrowing
-- by nothing; an argument that binds no key of the table the field reads at all; and a node
-- id the keys do state, read off an input object's field, on a list below the root, whose read does
-- not decode it yet. A node id named for an interface or union binds a node per member: one site, the detail the
-- first member's table by name.
SELECT t.graph_name, da.source_name, da.source_line, da.source_column,
       'LOOKUP_KEY_OFF_TABLE' AS code, MIN(n.bound) AS detail, 'occurrence-lookup-keys' AS stage
  FROM graphitron_occurrence_binding_table t
  JOIN graphitron_occurrence k
    ON k.graph_name = t.graph_name AND k.parent_coordinate = t.coordinate AND k.kind = 'FIELD_ARGUMENT'
  JOIN graphitron_occurrence_node_id n
    ON n.graph_name = k.graph_name AND n.coordinate = k.coordinate AND n.bound <> t.bound
  JOIN graphql_directive_application da
    ON da.graph_name = k.graph_name AND da.coordinate = k.element_coordinate
   AND da.directive_name = 'lookupKey'
 WHERE t.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                    WHERE lk.graph_name = t.graph_name AND lk.coordinate = t.coordinate
                      AND lk.bound = t.bound AND lk.key_coordinate = k.coordinate)
 GROUP BY t.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
SELECT t.graph_name, da.source_name, da.source_line, da.source_column,
       'LOOKUP_KEY_OFF_TABLE', MIN(n.bound), 'occurrence-lookup-keys'
  FROM graphitron_occurrence_binding_table t
  JOIN graphitron_occurrence k
    ON k.graph_name = t.graph_name AND k.parent_coordinate = t.coordinate AND k.kind = 'FIELD_ARGUMENT'
  JOIN graphitron_occurrence i
    ON i.graph_name = k.graph_name AND i.parent_coordinate = k.coordinate AND i.kind = 'INPUT_FIELD'
  JOIN graphitron_occurrence_node_id n
    ON n.graph_name = i.graph_name AND n.coordinate = i.coordinate AND n.bound <> t.bound
  JOIN graphql_directive_application da
    ON da.graph_name = k.graph_name AND da.coordinate = k.element_coordinate
   AND da.directive_name = 'lookupKey'
 WHERE t.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                    WHERE lk.graph_name = t.graph_name AND lk.coordinate = t.coordinate
                      AND lk.bound = t.bound AND lk.key_coordinate = i.coordinate)
 GROUP BY t.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- A @lookupKey argument that states no key at all, at the application, at the root or below it: neither
-- the argument nor any field of the input object it takes binds a column or a node id of the table the
-- lookup reads, so the lookup would narrow by fewer keys than were written, or by none. Each argument
-- is judged alone, so one missing among several keys is refused as all of them are. Read on the
-- field's one table: a return over several tables is LOOKUP_KEY_ON_UNBOUND_TYPE's, and a node id of
-- another table's node LOOKUP_KEY_OFF_TABLE's above. Silent where a field of the input object is refused
-- for why it states none, as an input object, a @condition or a @reference. The detail is the table the
-- lookup reads.
SELECT DISTINCT t.graph_name, da.source_name, da.source_line, da.source_column,
       'LOOKUP_KEY_UNBOUND', t.bound, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_binding_table t
  JOIN graphitron_occurrence k
    ON k.graph_name = t.graph_name AND k.parent_coordinate = t.coordinate AND k.kind = 'FIELD_ARGUMENT'
  JOIN graphql_directive_application da
    ON da.graph_name = k.graph_name AND da.coordinate = k.element_coordinate
   AND da.directive_name = 'lookupKey'
 WHERE t.graph_name = ?1
   -- The one table the field reads.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table t2
                    WHERE t2.graph_name = t.graph_name AND t2.coordinate = t.coordinate AND t2.bound <> t.bound)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                    WHERE x.graph_name = t.graph_name AND x.coordinate = t.coordinate
                      AND x.recognized_by = 'TABLE')
   -- At the root, a lookup and no other producer; below it, a producer or a field of its parent's query.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = t.graph_name AND p.coordinate = t.coordinate
                      AND p.start = 'ROOT' AND p.kind <> 'LOOKUP')
   -- A lookup over a routine's rows is refused whole, whatever its keys.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence o
                     JOIN graphitron_directive_application r
                       ON r.graph_name = o.graph_name AND r.coordinate = o.element_coordinate
                      AND r.directive_name = 'routine'
                    WHERE o.graph_name = t.graph_name AND o.coordinate = t.coordinate)
   -- No key of the argument's, itself or a field under it.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                     JOIN graphitron_occurrence ko
                       ON ko.graph_name = lk.graph_name AND ko.coordinate = lk.key_coordinate
                    WHERE lk.graph_name = t.graph_name AND lk.coordinate = t.coordinate
                      AND lk.bound = t.bound AND ko.argument_coordinate = k.coordinate)
   -- Not LOOKUP_KEY_OFF_TABLE's: no node id of another table at the argument or a field of it.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                    WHERE n.graph_name = k.graph_name AND n.coordinate = k.coordinate AND n.bound <> t.bound)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence i
                     JOIN graphitron_occurrence_node_id n
                       ON n.graph_name = i.graph_name AND n.coordinate = i.coordinate AND n.bound <> t.bound
                    WHERE i.graph_name = k.graph_name AND i.parent_coordinate = k.coordinate
                      AND i.kind = 'INPUT_FIELD')
   -- Not the field rule's, which says why a field of it states no key: an input object, or one with a
   -- @condition or a @reference.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence i
                     JOIN graphitron_occurrence_input_type it
                       ON it.graph_name = i.graph_name AND it.coordinate = i.coordinate
                    WHERE i.graph_name = k.graph_name AND i.parent_coordinate = k.coordinate
                      AND i.kind = 'INPUT_FIELD'
                      AND (it.type_kind = 'INPUT_OBJECT'
                           OR EXISTS (SELECT 1 FROM graphitron_occurrence_condition c
                                       WHERE c.graph_name = i.graph_name AND c.coordinate = i.coordinate)
                           OR EXISTS (SELECT 1 FROM graphitron_directive_application r
                                       WHERE r.graph_name = i.graph_name AND r.coordinate = i.element_coordinate
                                         AND r.directive_name = 'reference')))
UNION ALL
-- A node id read off a field of the input object a @lookupKey argument takes, on a list below the
-- root, at the application: a child list's read hands the id to its one key column undecoded, or
-- decodes the whole input object as one id, so the read compiles and fails on every call. The root
-- lookup and a single child decode it; a child list's is not generated yet. Whether the field returns
-- many is graphitron_field_many's. The detail is the input field's name.
SELECT DISTINCT lk.graph_name, da.source_name, da.source_line, da.source_column,
       'LOOKUP_KEY_NODE_ID_FIELD_UNSUPPORTED', i.name, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_lookup_key lk
  JOIN graphitron_occurrence i ON i.graph_name = lk.graph_name AND i.coordinate = lk.key_coordinate
  JOIN graphitron_occurrence k ON k.graph_name = i.graph_name AND k.coordinate = i.parent_coordinate
  JOIN graphql_directive_application da
    ON da.graph_name = k.graph_name AND da.coordinate = k.element_coordinate
   AND da.directive_name = 'lookupKey'
  JOIN graphitron_occurrence lo ON lo.graph_name = lk.graph_name AND lo.coordinate = lk.coordinate
  JOIN graphitron_field lf ON lf.graph_name = lo.graph_name AND lf.coordinate = lo.element_coordinate
  JOIN graphitron_field_many m
    ON m.graph_name = lf.graph_name AND m.type_name = lf.type_name AND m.field_name = lf.field_name
 WHERE lk.graph_name = ?1 AND lk.key_kind = 'NODE_ID' AND lk.field_ordinal >= 0
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = lk.graph_name AND p.coordinate = lk.coordinate
                      AND p.start = 'ROOT')
UNION ALL
-- A @lookupKey read whose records are rows of no one table, at the root or below it, at the field: a union or an
-- interface whose participants are told apart by their tables, an interface naming a @table of its
-- own among them, or a type bound to no table. A lookup narrows one table's rows by columns of it,
-- and such a return has no one table for the keys to be columns of. A node fetcher reads its rows by
-- the id's type instead, a connection is LOOKUP_KEY_ON_CONNECTION's, and a return whose participants
-- a discriminator tells apart LOOKUP_DISCRIMINATED_UNSUPPORTED's. Once per field however many places it
-- is reached at. The detail is the type returned.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'LOOKUP_KEY_ON_UNBOUND_TYPE', f.named_type, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer p
  LEFT JOIN graphitron_occurrence_producer_result r ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1
   AND (p.kind = 'LOOKUP' AND p.start = 'ROOT'
        OR p.kind IN ('SELECT', 'LOOKUP') AND p.start = 'CHILD'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence a
                         JOIN graphql_directive_application da
                           ON da.graph_name = a.graph_name AND da.coordinate = a.element_coordinate
                          AND da.directive_name = 'lookupKey'
                        WHERE a.graph_name = p.graph_name AND a.parent_coordinate = p.coordinate
                          AND a.kind = 'FIELD_ARGUMENT')
           -- A lookup over a routine's rows is refused whole, whatever it returns.
           AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application rt
                            WHERE rt.graph_name = f.graph_name AND rt.coordinate = f.coordinate
                              AND rt.directive_name = 'routine'))
   AND (r.table_name IS NULL
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                    WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate
                      AND x.recognized_by = 'TABLE'))
   AND (r.shape IS NULL OR r.shape <> 'CONNECTION')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_node pn
                    WHERE pn.graph_name = p.graph_name AND pn.coordinate = p.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                    WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate
                      AND x.recognized_by = 'DISCRIMINATOR')
UNION ALL
-- A @lookupKey read returning an interface whose participants a discriminator tells apart on its
-- table, at the root or below it, at the field: the lookup would join its keys' rows on the shared
-- table and hand each to its participant, and that read is not generated yet. The detail is the type
-- returned.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'LOOKUP_DISCRIMINATED_UNSUPPORTED', f.named_type, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1
   AND (p.kind = 'LOOKUP' AND p.start = 'ROOT'
        OR p.kind IN ('SELECT', 'LOOKUP') AND p.start = 'CHILD'
           AND EXISTS (SELECT 1 FROM graphitron_occurrence a
                         JOIN graphql_directive_application da
                           ON da.graph_name = a.graph_name AND da.coordinate = a.element_coordinate
                          AND da.directive_name = 'lookupKey'
                        WHERE a.graph_name = p.graph_name AND a.parent_coordinate = p.coordinate
                          AND a.kind = 'FIELD_ARGUMENT')
           -- A lookup over a routine's rows is refused whole, whatever it returns.
           AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application rt
                            WHERE rt.graph_name = f.graph_name AND rt.coordinate = f.coordinate
                              AND rt.directive_name = 'routine'))
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate
                  AND x.recognized_by = 'DISCRIMINATOR')
UNION ALL
-- A @lookupKey argument on a field read by the records its parent hands over, those of a member of its
-- object or several a producer handed back, at the application: the records decide the positions, so the
-- request's keys have none to answer. Under a write it is WRITE_DATA_FIELD_DIRECTIVE's. The detail is
-- the table of the records.
SELECT DISTINCT k.graph_name, da.source_name, da.source_line, da.source_column,
       'LOOKUP_KEY_UNDER_OBJECT', k.key_table, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_source_key k
  JOIN graphitron_occurrence a
    ON a.graph_name = k.graph_name AND a.parent_coordinate = k.coordinate AND a.kind = 'FIELD_ARGUMENT'
  JOIN graphql_directive_application da
    ON da.graph_name = a.graph_name AND da.coordinate = a.element_coordinate
   AND da.directive_name = 'lookupKey'
 WHERE k.graph_name = ?1 AND (k.read = 'ACCESSOR' OR k.arity = 'MANY')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence o
                     JOIN graphitron_occurrence_producer w
                       ON w.graph_name = o.graph_name AND w.coordinate = o.parent_coordinate
                      AND w.kind IN ('INSERT', 'UPDATE', 'DELETE')
                    WHERE o.graph_name = k.graph_name AND o.coordinate = k.coordinate)
UNION ALL
-- A lookup, at the root or below it, whose keys and answer disagree on being many, at the field: a
-- lookup answers one place per key it is given, so a list of keys answers a list and one key one value.
-- Read off the arguments stating keys, a list where any of them is or holds one; another argument
-- narrows the rows and counts for nothing. A node fetcher's ids are its own. The detail is the type
-- returned.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'LOOKUP_CARDINALITY_DISAGREES', f.named_type, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_lookup_key p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_node pn
                    WHERE pn.graph_name = p.graph_name AND pn.coordinate = p.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field_target ft
                    WHERE ft.graph_name = f.graph_name AND ft.type_name = f.type_name
                      AND ft.field_name = f.field_name AND ft.wrapper_type_name IS NOT NULL)
   AND f.is_list = (0 = (SELECT COUNT(*) FROM graphitron_occurrence_lookup_key lk
                           JOIN graphitron_occurrence ko
                             ON ko.graph_name = lk.graph_name AND ko.coordinate = lk.key_coordinate
                           JOIN graphitron_occurrence_input_type ki
                             ON ki.graph_name = ko.graph_name AND ki.coordinate = ko.coordinate
                           LEFT JOIN graphitron_occurrence_input_type ai
                             ON ai.graph_name = ko.graph_name AND ai.coordinate = ko.argument_coordinate
                          WHERE lk.graph_name = p.graph_name AND lk.coordinate = p.coordinate
                            AND (ki.is_list OR ai.is_list)))
