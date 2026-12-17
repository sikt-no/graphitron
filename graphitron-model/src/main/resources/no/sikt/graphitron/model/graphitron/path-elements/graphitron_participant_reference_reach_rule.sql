-- Participant reference reach rule: the rows the path-elements stage writes into
-- graphitron_participant_reference_reach. Each foreign key an element of a joined participant's
-- @discriminator reference resolves to, through its written key, that runs from the participant's
-- table to the base, whatever else the reference writes: judging its shape is the defect rule's.
SELECT DISTINCT p.graph_name, p.participant_type, p.base_source_name, p.base_schema, p.base_table,
       rc.source_name AS constraint_source_name, rc.table_schema AS constraint_schema,
       rc.table_name AS constraint_table, rc.constraint_name
  FROM graphitron_joined_participant p
  JOIN graphitron_ast_reference_element_entry e
    ON e.graph_name = p.graph_name AND e.source_name = p.source_name
   AND e.application_line = p.source_line AND e.application_column = p.source_column
  JOIN graphitron_path_element_written_key wk
    ON wk.graph_name = e.graph_name AND wk.source_name = e.source_name
   AND wk.source_line = e.source_line AND wk.source_column = e.source_column
  JOIN sql_referential_constraint rc
    ON rc.source_name = wk.constraint_source_name AND rc.table_schema = wk.constraint_schema
   AND rc.table_name = wk.constraint_table AND rc.constraint_name = wk.constraint_name
 WHERE p.graph_name = ?1
   AND rc.source_name = p.detail_source_name AND rc.table_schema = p.detail_schema
   AND rc.table_name = p.detail_table AND rc.referenced_source_name = p.base_source_name
   AND rc.referenced_schema = p.base_schema AND rc.referenced_table = p.base_table
