-- Lookup key field defect rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_entry_defect for a field of the input object a @lookupKey argument takes that the lookup
-- reads no key from, or several where a row of keys has one place. For example keys: [FilmKey!]!
-- @lookupKey, where FilmKey holds an input object beside its filmId, gives one
-- LOOKUP_KEY_NESTED_INPUT_UNSUPPORTED row at that field.
--
-- A lookup joins the rows it is given, each argument's fields the columns of one row, so what a field
-- cannot be is an input object of its own, whose fields the join does not reach yet; one its own
-- @condition alone reads, an overriding one, which stands in for its column, or one on a field that
-- names no column; one reaching its column over a @reference, which is a column of another table, or of another row where the
-- path comes back to the list's own; or a
-- list, whose values would each be a row. An overriding @condition on the argument or the field of the
-- query leaves the keys as they are. A field draws the first that holds. At the input field, the detail
-- the argument.
SELECT x.graph_name, x.source_name, x.source_line, x.source_column, x.code, MIN(x.name) AS detail,
       'occurrence-lookup-keys' AS stage
  FROM (SELECT i.graph_name, el.source_name, el.source_line, el.source_column, k.name,
               CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN 'LOOKUP_KEY_NESTED_INPUT_UNSUPPORTED'
                    WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_condition c
                                  WHERE c.graph_name = i.graph_name AND c.coordinate = i.coordinate
                                    AND (c.override_written OR lk.key_coordinate IS NULL))
                    THEN 'LOOKUP_KEY_FIELD_CONDITION_UNSUPPORTED'
                    -- A node id of another table's node is LOOKUP_KEY_OFF_TABLE's, or a key; one of the
                    -- list's own, at the end of a path back to its table, is no key either.
                    WHEN lk.key_coordinate IS NULL
                     AND EXISTS (SELECT 1 FROM graphitron_directive_application r
                                  WHERE r.graph_name = i.graph_name AND r.coordinate = i.element_coordinate
                                    AND r.directive_name = 'reference')
                     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                                      WHERE n.graph_name = i.graph_name AND n.coordinate = i.coordinate
                                        AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table nt
                                                         WHERE nt.graph_name = k.graph_name
                                                           AND nt.coordinate = k.parent_coordinate
                                                           AND nt.bound = n.bound))
                    THEN 'LOOKUP_KEY_REFERENCE_UNSUPPORTED'
                    WHEN lk.key_coordinate IS NOT NULL AND it.is_list
                    THEN 'LOOKUP_KEY_LIST_FIELD_UNSUPPORTED' END AS code
          FROM graphitron_occurrence k
          JOIN graphql_directive_application da
            ON da.graph_name = k.graph_name AND da.coordinate = k.element_coordinate AND da.directive_name = 'lookupKey'
          JOIN graphitron_occurrence i
            ON i.graph_name = k.graph_name AND i.parent_coordinate = k.coordinate AND i.kind = 'INPUT_FIELD'
          JOIN graphitron_occurrence_input_type it ON it.graph_name = i.graph_name AND it.coordinate = i.coordinate
          JOIN graphql_ast_element_entry el
            ON el.graph_name = i.graph_name AND el.coordinate = i.element_coordinate
          LEFT JOIN graphitron_occurrence_lookup_key lk
            ON lk.graph_name = k.graph_name AND lk.coordinate = k.parent_coordinate AND lk.key_coordinate = i.coordinate
         WHERE k.graph_name = ?1 AND k.kind = 'FIELD_ARGUMENT'
           -- The field reads one table; what else a @lookupKey argument may sit on is refused on its own.
           AND EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table t
                        WHERE t.graph_name = k.graph_name AND t.coordinate = k.parent_coordinate)) x
 WHERE x.code IS NOT NULL
 GROUP BY x.graph_name, x.source_name, x.source_line, x.source_column, x.code
