-- The member of a built class a node id fills: one row per node id occurrence with a MEMBER binding.
-- For example Mutation.assignOccupantRecord(in.occupant:) fills OccupantRecordAssignment#occupant.
-- The slot each is, written into graphitron_occurrence_node_id_slot ahead of the subtype, from
-- graphitron_occurrence_node_id_slot_member_rule's query with the select list cut to the slot's
-- columns.
SELECT bm.graph_name,
       bm.coordinate,
       bm.bound AS slot,
       'MEMBER' AS kind,
       f.list_depth,
       w.erased_class,
       w.element_class,
       w.delivery,
       w.source_name AS type_source_name,
       w.slot_type AS declared_type,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_binding_member bm
  JOIN graphitron_occurrence o ON o.graph_name = bm.graph_name AND o.coordinate = bm.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN code_write_slot w
    ON w.source_name = bm.slot_source_name AND w.class_name = bm.class_name
   AND w.method_name = bm.slot_method_name AND w.descriptor = bm.slot_descriptor
   AND w.position = bm.slot_position
 -- A node id: one written with @nodeId, whether or not it binds a node table, or one the
 -- binding infers, an id: ID with neither @nodeId nor @field.
 WHERE bm.graph_name = ?1
   AND (EXISTS (SELECT 1 FROM graphitron_binding_claim cl
                 WHERE cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
                   AND cl.kind = 'NODE_ID')
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k
                    WHERE k.graph_name = o.graph_name AND k.coordinate = o.coordinate))
