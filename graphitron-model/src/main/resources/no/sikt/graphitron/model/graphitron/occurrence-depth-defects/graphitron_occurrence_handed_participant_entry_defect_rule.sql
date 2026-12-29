-- Handed participant defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect for a union or interface off a handed record with a member on that record's
-- own table. For example a payload a @service fills with a film's record, holding related: Related
-- where Related = Film | Inventory, gives one PARTICIPANT_ON_HANDED_RECORD_UNSUPPORTED row at related.
--
-- Each member is read by the one key between the record's table and its own, and none is inferred from
-- a table to itself: the member's row would be the record's own, which no branch reads yet. Under a
-- type with a @table the same member is NO_ROUTE_TO_TARGET's, and a member a @referenceFor on the
-- field names is read along that path.
-- The record is the payload's own, or the one a member of its object hands over. At the field, the
-- detail the member, the first by name.
SELECT k.graph_name, el.source_name, el.source_line, el.source_column,
       'PARTICIPANT_ON_HANDED_RECORD_UNSUPPORTED' AS code, MIN(pt.participant_type) AS detail,
       'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_source_key k
  JOIN graphitron_occurrence_participant pt
    ON pt.graph_name = k.graph_name AND pt.coordinate = k.coordinate AND pt.recognized_by = 'TABLE'
   AND pt.table_source_name = k.key_source_name AND pt.table_schema = k.key_schema
   AND pt.table_name = k.key_table
  JOIN graphitron_occurrence o ON o.graph_name = k.graph_name AND o.coordinate = k.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE k.graph_name = ?1 AND k.key_of = 'SOURCE'
   AND (k.read = 'ACCESSOR'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                    WHERE st.graph_name = k.graph_name AND st.coordinate = k.coordinate
                      AND st.basis = 'HANDED'))
   -- A path written for the member on the field; one on an interface's field is not followed here.
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim c
                    WHERE c.graph_name = o.graph_name AND c.element_coordinate = o.element_coordinate
                      AND c.target_type = pt.participant_type)
 GROUP BY k.graph_name, el.source_name, el.source_line, el.source_column
