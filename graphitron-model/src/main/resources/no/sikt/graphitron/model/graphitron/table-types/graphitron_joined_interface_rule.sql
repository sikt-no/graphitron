-- Joined interface rule: the rows the table-types stage writes into graphitron_joined_interface.
-- An interface writing @discriminate and bound to a table, the base, with a member that is a
-- participant of that base on a table of its own. One row per interface: two interfaces on one base
-- are a row each, and an interface every member of which sits on the base is none.
SELECT it.graph_name, it.type_name, it.table_source_name, it.table_schema, it.table_name
  FROM graphitron_tabletype it
 WHERE it.graph_name = ?1 AND it.named_type_kind = 'INTERFACE'
   AND EXISTS (SELECT 1 FROM graphql_directive_application ca
                WHERE ca.graph_name = it.graph_name AND ca.coordinate = it.type_name
                  AND ca.directive_name = 'discriminate')
   AND EXISTS (SELECT 1
                 FROM graphitron_type_member m
                 JOIN graphitron_joined_participant p
                   ON p.graph_name = m.graph_name AND p.participant_type = m.member_type_name
                WHERE m.graph_name = it.graph_name AND m.container_name = it.type_name
                  AND m.container_kind = 'INTERFACE'
                  AND p.base_source_name = it.table_source_name AND p.base_schema = it.table_schema
                  AND p.base_table = it.table_name)
