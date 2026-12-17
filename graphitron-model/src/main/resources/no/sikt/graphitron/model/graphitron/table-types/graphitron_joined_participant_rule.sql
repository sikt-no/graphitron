-- Joined participant rule: the rows the table-types stage writes into graphitron_joined_participant.
-- A type writing @discriminator that is a member of an interface writing @discriminate and bound to a
-- table, the base, the type bound to a table of its own other than the base, at its @discriminator.
-- One row per participant and base: a type implementing two discriminated interfaces on different
-- tables is a participant of each, and two on one table are one row.
SELECT DISTINCT va.graph_name, va.coordinate AS participant_type,
       bt.table_source_name AS base_source_name, bt.table_schema AS base_schema, bt.table_name AS base_table,
       dt.table_source_name AS detail_source_name, dt.table_schema AS detail_schema,
       dt.table_name AS detail_table,
       v.source_name, v.source_line, v.source_column
  FROM graphitron_ast_discriminator_entry v
  JOIN graphql_directive_application va
    ON va.graph_name = v.graph_name AND va.source_name = v.source_name
   AND va.source_line = v.source_line AND va.source_column = v.source_column
  JOIN graphitron_type_member m
    ON m.graph_name = va.graph_name AND m.member_type_name = va.coordinate AND m.container_kind = 'INTERFACE'
  JOIN graphql_directive_application ca
    ON ca.graph_name = m.graph_name AND ca.coordinate = m.container_name AND ca.directive_name = 'discriminate'
  JOIN graphitron_tabletype bt ON bt.graph_name = m.graph_name AND bt.type_name = m.container_name
  JOIN graphitron_tabletype dt ON dt.graph_name = va.graph_name AND dt.type_name = va.coordinate
 WHERE v.graph_name = ?1
   AND NOT (dt.table_source_name = bt.table_source_name AND dt.table_schema = bt.table_schema
            AND dt.table_name = bt.table_name)
