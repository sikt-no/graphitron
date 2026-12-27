-- The call parameter each node id's place is reached through, the rows the occurrence-builds stage
-- writes into graphitron_occurrence_node_id_slot_call. For example Query.greetings(userId:) lands
-- on the userId parameter of its @service, one row naming that parameter. Every call's, whatever
-- its kind: which kinds a reader judges is the reader's to say, through the parameter's call kind.
-- A parameter slot: the call parameter it is.
SELECT sp.graph_name, sp.coordinate, sp.slot, sp.call_coordinate, sp.call, sp.position
  FROM graphitron_occurrence_node_id_slot_parameter sp
 WHERE sp.graph_name = ?1
UNION ALL
-- A member or record slot: the call parameter its root argument fills, the input object above the
-- id being built into the class or record the slot is.
SELECT DISTINCT s.graph_name, s.coordinate, s.slot, rp.call_coordinate, rp.call, rp.position
  FROM graphitron_occurrence_node_id_slot s
  JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
  JOIN graphitron_occurrence_binding_parameter rp
    ON rp.graph_name = o.graph_name AND rp.coordinate = o.argument_coordinate
 WHERE s.graph_name = ?1 AND s.kind IN ('MEMBER', 'RECORD')
