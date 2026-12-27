-- Lookup key defect rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_entry_defect.
-- What a @lookupKey the keys above cannot state, at the application: a node id of a node on another
-- table than the list reads, as the argument itself, or as a field of the input object it takes whose
-- path's one foreign key does not carry every key position back to the list's table, either narrowing
-- by nothing; an argument of a root lookup that binds no key of the table it reads at all; and a node
-- id the keys do state, read off an input object's field, on a list below the root, whose read does
-- not decode it yet; and keys the list states but cannot join, more key columns than a typed row
-- holds. A node id named for an interface or union binds a node per member: one site, the detail the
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
-- A @lookupKey argument of a root lookup that states no key at all, at the application: neither the
-- argument nor any field of the input object it takes binds a column or a node id of the table the
-- lookup reads, so the lookup would narrow by fewer keys than were written, or by none. Each argument
-- is judged alone, so one missing among several keys is refused as all of them are. Read on the
-- field's one table: a return over several tables is LOOKUP_KEY_ON_UNBOUND_TYPE's, and a node id of
-- another table's node LOOKUP_KEY_OFF_TABLE's above. The detail is the table the lookup reads.
SELECT DISTINCT p.graph_name, da.source_name, da.source_line, da.source_column,
       'LOOKUP_KEY_UNBOUND', t.bound, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_result r ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence_binding_table t
    ON t.graph_name = r.graph_name AND t.coordinate = r.coordinate
   AND t.table_source_name = r.table_source_name AND t.table_schema = r.table_schema
   AND t.table_name = r.table_name
  JOIN graphitron_occurrence k
    ON k.graph_name = t.graph_name AND k.parent_coordinate = t.coordinate AND k.kind = 'FIELD_ARGUMENT'
  JOIN graphql_directive_application da
    ON da.graph_name = k.graph_name AND da.coordinate = k.element_coordinate
   AND da.directive_name = 'lookupKey'
 WHERE p.graph_name = ?1 AND p.kind = 'LOOKUP' AND p.start = 'ROOT'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                    WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate
                      AND x.recognized_by = 'TABLE')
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
UNION ALL
-- A node id read off a field of the input object a @lookupKey argument takes, on a list below the
-- root, at the application: a child's read hands the id to its one key column undecoded, or decodes
-- the whole input object as one id, so the read compiles and fails on every call. The root lookup
-- decodes it; a child's is not generated yet. The detail is the input field's name.
SELECT DISTINCT lk.graph_name, da.source_name, da.source_line, da.source_column,
       'LOOKUP_KEY_NODE_ID_FIELD_UNSUPPORTED', i.name, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_lookup_key lk
  JOIN graphitron_occurrence i ON i.graph_name = lk.graph_name AND i.coordinate = lk.key_coordinate
  JOIN graphitron_occurrence k ON k.graph_name = i.graph_name AND k.coordinate = i.parent_coordinate
  JOIN graphql_directive_application da
    ON da.graph_name = k.graph_name AND da.coordinate = k.element_coordinate
   AND da.directive_name = 'lookupKey'
 WHERE lk.graph_name = ?1 AND lk.key_kind = 'NODE_ID' AND lk.field_ordinal >= 0
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = lk.graph_name AND p.coordinate = lk.coordinate
                      AND p.start = 'ROOT')
UNION ALL
-- A list narrowed by more key columns than the rows its keys are joined to can hold, at the field, at
-- the root and below it alike: the keys are joined as typed jOOQ rows of an index and one value per key
-- column, a column key one and a node id one per key position of its node, and jOOQ types rows up to
-- the widest RowN only. Counted per table the list reads, and reported once at the field, every
-- occurrence and every table it reads answering one site. The detail is the widest count.
SELECT w.graph_name, w.source_name, w.source_line, w.source_column,
       'LOOKUP_KEY_TOO_WIDE_UNSUPPORTED', CAST(MAX(w.width) AS VARCHAR), 'occurrence-lookup-keys'
  FROM (SELECT lk.graph_name, el.source_name, el.source_line, el.source_column, COUNT(*) AS width
          FROM graphitron_occurrence_lookup_key lk
          JOIN graphitron_occurrence o ON o.graph_name = lk.graph_name AND o.coordinate = lk.coordinate
          JOIN graphql_ast_element_entry el
            ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
          LEFT JOIN graphitron_occurrence_node_id n
            ON lk.key_kind = 'NODE_ID' AND n.graph_name = lk.graph_name AND n.coordinate = lk.key_coordinate
           AND n.bound = lk.key_bound
         WHERE lk.graph_name = ?1
         GROUP BY lk.graph_name, lk.coordinate, lk.bound, el.source_name, el.source_line, el.source_column) w
 WHERE w.graph_name = ?1 AND w.width + 1 > (SELECT MAX(t.degree) FROM code_tuple_class t WHERE t.kind = 'ROW')
 GROUP BY w.graph_name, w.source_name, w.source_line, w.source_column
UNION ALL
-- A root @lookupKey read whose records are rows of no one table, at the field: a union or an
-- interface whose participants are told apart by their tables, an interface naming a @table of its
-- own among them, or a type bound to no table. A lookup narrows one table's rows by columns of it,
-- and such a return has no one table for the keys to be columns of. A node fetcher reads its rows by
-- the id's type instead, a connection is LOOKUP_KEY_ON_CONNECTION's, and a return whose participants
-- a discriminator tells apart LOOKUP_DISCRIMINATED_UNSUPPORTED's. The detail is the type returned.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'LOOKUP_KEY_ON_UNBOUND_TYPE', f.named_type, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer p
  LEFT JOIN graphitron_occurrence_producer_result r ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'LOOKUP' AND p.start = 'ROOT'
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
-- A root @lookupKey read returning an interface whose participants a discriminator tells apart on
-- its table, at the field: the lookup would join its keys' rows on the shared table and hand each to
-- its participant, and that read is not generated yet. The detail is the type returned.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'LOOKUP_DISCRIMINATED_UNSUPPORTED', f.named_type, 'occurrence-lookup-keys'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'LOOKUP' AND p.start = 'ROOT'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                WHERE x.graph_name = p.graph_name AND x.coordinate = p.coordinate
                  AND x.recognized_by = 'DISCRIMINATOR')
