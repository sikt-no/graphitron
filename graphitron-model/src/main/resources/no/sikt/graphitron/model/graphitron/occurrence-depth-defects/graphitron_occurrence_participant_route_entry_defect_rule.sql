-- Participant route defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect for a union or interface over participants each on a table of their own
-- whose path to a participant starts in a way no load reads yet. One row per field, at the field, the
-- detail the participant, the first by name.
--
-- A list or a connection whose path to a participant leaves the parent's table by columns outside
-- the parent table's row key: a foreign key the parent holds, as customer.address_id reaching an
-- address. Such a participant is one row per parent, which a single field reads; a list or a page of
-- them, every parent's at once, is not generated yet. For example addresses: [Located!] on Customer,
-- where Located = AddressP | RentalP, gives one PARTICIPANT_KEY_ON_PARENT_IN_A_LIST_UNSUPPORTED row
-- at addresses with the detail AddressP.
SELECT res.graph_name, el.source_name, el.source_line, el.source_column,
       'PARTICIPANT_KEY_ON_PARENT_IN_A_LIST_UNSUPPORTED' AS code, MIN(pt.participant_type) AS detail,
       'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer_result res
  JOIN graphitron_occurrence_participant pt
    ON pt.graph_name = res.graph_name AND pt.coordinate = res.coordinate AND pt.recognized_by = 'TABLE'
  JOIN graphitron_join_path_step_column c
    ON c.graph_name = pt.graph_name AND c.coordinate = pt.coordinate
   AND c.target_type = pt.participant_type AND c.position = 0
  JOIN graphitron_occurrence o ON o.graph_name = res.graph_name AND o.coordinate = res.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE res.graph_name = ?1 AND res.shape IN ('RECORD_LIST', 'CONNECTION')
   AND NOT EXISTS (SELECT 1 FROM sql_row_key k
                     JOIN sql_constraint_column kc
                       ON kc.source_name = k.source_name AND kc.table_schema = k.table_schema
                      AND kc.table_name = k.table_name AND kc.constraint_name = k.constraint_name
                    WHERE k.source_name = c.from_source_name AND k.table_schema = c.from_schema
                      AND k.table_name = c.from_table AND kc.column_name = c.from_column)
 GROUP BY res.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A path to a participant whose first element names a key, or a table a key is inferred to, and a
-- condition beside it: the condition filters the rows the key reaches from the parent's table, and
-- no load over the participants applies a condition on that first step yet, so its rows would
-- survive it. A condition standing alone on the first element is how the step is joined, and a
-- condition on a later element filters that element's rows; both are read. For example
-- thing: ActorThing @referenceFor(type: "ActorP", path: [{key: "film_actor_film_id_fkey", condition:
-- {...}}, {key: "film_actor_actor_id_fkey"}]) on Film gives one PARTICIPANT_FIRST_HOP_FILTER_UNSUPPORTED
-- row at thing with the detail ActorP.
SELECT o.graph_name, el.source_name, el.source_line, el.source_column,
       'PARTICIPANT_FIRST_HOP_FILTER_UNSUPPORTED' AS code, MIN(pt.participant_type) AS detail,
       'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_participant pt
  JOIN graphitron_join_path_step_key sk
    ON sk.graph_name = pt.graph_name AND sk.coordinate = pt.coordinate
   AND sk.target_type = pt.participant_type AND sk.position = 0
  JOIN graphitron_occurrence o ON o.graph_name = pt.graph_name AND o.coordinate = pt.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE pt.graph_name = ?1 AND pt.recognized_by = 'TABLE'
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_method m
                WHERE m.graph_name = sk.graph_name AND m.coordinate = sk.coordinate
                  AND m.target_type = sk.target_type AND m.position = 0)
 GROUP BY o.graph_name, el.source_name, el.source_line, el.source_column
