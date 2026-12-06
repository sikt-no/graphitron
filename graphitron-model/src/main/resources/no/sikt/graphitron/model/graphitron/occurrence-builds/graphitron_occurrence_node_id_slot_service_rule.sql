-- The @service parameter each node id's place is reached through, the rows the occurrence-builds stage
-- writes into graphitron_occurrence_node_id_slot_service. For example Query.greetings(userId:) lands
-- on the userId parameter of its @service, one row naming that parameter.
-- A parameter slot: the call parameter it is, where the call is a @service's.
SELECT sp.graph_name, sp.coordinate, sp.slot, sp.call_coordinate, sp.call, sp.position
  FROM graphitron_occurrence_node_id_slot_parameter sp
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = sp.graph_name AND cp.coordinate = sp.call_coordinate AND cp.call = sp.call
   AND cp.position = sp.position
 WHERE sp.graph_name = ?1 AND cp.call_kind = 'SERVICE'
UNION ALL
-- A member or record slot: the @service parameter its root argument fills, the input object above
-- the id being built into the class or record the slot is.
SELECT s.graph_name, s.coordinate, s.slot, rp.coordinate, rp.call, rp.position
  FROM graphitron_occurrence_node_id_slot s
  JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
  JOIN graphitron_occurrence_call_parameter rp
    ON rp.graph_name = o.graph_name AND rp.fill = 'ARGUMENT'
   AND rp.landing_coordinate = o.argument_coordinate AND rp.call_kind = 'SERVICE'
 WHERE s.graph_name = ?1 AND s.kind IN ('MEMBER', 'RECORD')
