-- Lookup key field defect rule: the rows the occurrence-lookup-keys stage writes into
-- graphitron_entry_defect for a field of the input object a @lookupKey argument takes that the lookup
-- reads no key from. For example keys: [FilmKey!]! @lookupKey, where FilmKey holds an input object
-- beside its filmId, gives one LOOKUP_KEY_NESTED_INPUT_UNSUPPORTED row at that field.
--
-- A lookup joins the rows it is given, each argument's fields the columns of one row, so what a field
-- cannot be is an input object of its own, whose fields the join does not reach yet, or one its own
-- @condition alone reads: an overriding one, which stands in for its column, or one on a field that
-- names no column. An overriding @condition on the argument or the field
-- of the query leaves the keys as they are. At the input field, the detail the argument.
SELECT i.graph_name, el.source_name, el.source_line, el.source_column,
       CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN 'LOOKUP_KEY_NESTED_INPUT_UNSUPPORTED'
            ELSE 'LOOKUP_KEY_FIELD_CONDITION_UNSUPPORTED' END AS code,
       MIN(k.name) AS detail, 'occurrence-lookup-keys' AS stage
  FROM graphitron_occurrence k
  JOIN graphql_directive_application da
    ON da.graph_name = k.graph_name AND da.coordinate = k.element_coordinate AND da.directive_name = 'lookupKey'
  JOIN graphitron_occurrence i
    ON i.graph_name = k.graph_name AND i.parent_coordinate = k.coordinate AND i.kind = 'INPUT_FIELD'
  JOIN graphitron_occurrence_input_type it ON it.graph_name = i.graph_name AND it.coordinate = i.coordinate
  JOIN graphql_ast_element_entry el
    ON el.graph_name = i.graph_name AND el.coordinate = i.element_coordinate
 WHERE k.graph_name = ?1 AND k.kind = 'FIELD_ARGUMENT'
   -- The field reads one table; what else a @lookupKey argument may sit on is refused on its own.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_binding_table t
                WHERE t.graph_name = k.graph_name AND t.coordinate = k.parent_coordinate)
   AND (it.type_kind = 'INPUT_OBJECT'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_condition c
                    WHERE c.graph_name = i.graph_name AND c.coordinate = i.coordinate
                      AND (c.override_written
                           OR NOT EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                                           WHERE lk.graph_name = k.graph_name AND lk.coordinate = k.parent_coordinate
                                             AND lk.key_coordinate = i.coordinate))))
 GROUP BY i.graph_name, el.source_name, el.source_line, el.source_column,
          CASE WHEN it.type_kind = 'INPUT_OBJECT' THEN 'LOOKUP_KEY_NESTED_INPUT_UNSUPPORTED'
               ELSE 'LOOKUP_KEY_FIELD_CONDITION_UNSUPPORTED' END
