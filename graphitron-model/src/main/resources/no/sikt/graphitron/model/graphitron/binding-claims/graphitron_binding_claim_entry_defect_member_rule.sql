-- One member a polymorphic @nodeId's defect names, the rows the binding-claims stage writes into
-- graphitron_entry_defect_member. For example a union of Customer, Staff and Rental, Rental bound to
-- a table and no node, draws a NODE_ID_MEMBER_NOT_NODE_TYPE row for Rental. Written with the stage
-- ?2, before the stage raises the defect at the @nodeId from it.
-- An interface or union named by typeName: is valid wherever a @nodeId is written, an id of it
-- standing for an id of one of its members, so every member has to be a node: one with no table, or
-- bound to a table and not a node, has no type id and key to decode against. A member carrying @node
-- that did not resolve is left to its own defects, and a container carrying @table itself, which binds
-- one table and no members, to NODE_ID_SINGLE_TABLE_CONTAINER.
SELECT DISTINCT da.graph_name,
       da.source_name,
       da.source_line,
       da.source_column,
       'NODE_ID_MEMBER_NOT_NODE_TYPE' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       pm.member_type_name
  FROM graphitron_binding_claim_container k
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = k.graph_name AND cl.coordinate = k.coordinate AND cl.kind = k.kind
   AND cl.claimer = k.claimer
  JOIN graphitron_type_member pm
    ON pm.graph_name = cl.graph_name AND pm.container_name = cl.named
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = k.graph_name AND da.coordinate = k.coordinate
   AND da.directive_name = 'nodeId'
 WHERE k.graph_name = ?1 AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ct
                    WHERE ct.graph_name = cl.graph_name AND ct.type_name = cl.named)
   AND NOT EXISTS (SELECT 1 FROM graphitron_node nd
                    WHERE nd.graph_name = pm.graph_name AND nd.type_name = pm.member_type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application nn
                    WHERE nn.graph_name = pm.graph_name AND nn.coordinate = pm.member_type_name
                      AND nn.directive_name = 'node')
