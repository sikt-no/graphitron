-- One member a polymorphic @nodeId's defect names, the rows the occurrence-builds stage writes into
-- graphitron_entry_defect_member. For example a union of two node types whose @nodeId lands on a
-- parameter taking one of their records draws a NODE_ID_SLOT_NOT_SUPERTYPE_OF_MEMBER row for the
-- other. Written with the stage ?2, before the stage raises the defect at the @nodeId from it.
-- The members a polymorphic @nodeId's per-member defects name, at the @nodeId: a table-bound
-- member that is no node, and a member the id binds whose record the parameter or bean member
-- cannot take, which is a member graphitron_occurrence_node_id_shape states no shape for at the
-- slot. occurrence-builds' rule, beside the slots it judges; an id's places under a @service are the
-- ones graphitron_occurrence_node_id_slot_service states, which the stage stores first.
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
  -- A member of the container on a table that is no node.
  JOIN graphitron_type_member pm
    ON pm.graph_name = cl.graph_name AND pm.container_name = cl.named
  JOIN graphitron_tabletype tt
    ON tt.graph_name = pm.graph_name AND tt.type_name = pm.member_type_name
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = k.graph_name AND da.coordinate = k.coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
 WHERE k.graph_name = ?1 AND da.source_line IS NOT NULL
   -- The id lands at some place under a @service.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence so
                 JOIN graphitron_occurrence_node_id_slot_service ss
                   ON ss.graph_name = so.graph_name AND ss.coordinate = so.coordinate
                WHERE so.graph_name = k.graph_name AND so.element_coordinate = k.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype ct
                    WHERE ct.graph_name = cl.graph_name AND ct.type_name = cl.named)
   AND NOT EXISTS (SELECT 1 FROM graphitron_node nd
                    WHERE nd.graph_name = pm.graph_name AND nd.type_name = pm.member_type_name)
UNION ALL
-- A member the id binds whose record the slot cannot take: no decode shape lands it there.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_SLOT_NOT_SUPERTYPE_OF_MEMBER', CAST(?2 AS VARCHAR), n.node_type_name
  FROM graphitron_occurrence_node_id_slot s
  JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
  JOIN graphitron_binding_claim_container k
    ON k.graph_name = o.graph_name AND k.coordinate = o.element_coordinate
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = k.graph_name AND cl.coordinate = k.coordinate AND cl.kind = k.kind
   AND cl.claimer = k.claimer
  JOIN graphitron_occurrence_node_id n
    ON n.graph_name = s.graph_name AND n.coordinate = s.coordinate AND n.position = 0
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
 WHERE s.graph_name = ?1 AND da.source_line IS NOT NULL AND s.kind IN ('PARAMETER', 'MEMBER') AND s.landing_class IS NOT NULL
   AND s.slot_shape <> 'MISMATCH'
   -- A place under a @service.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot_service ss
                WHERE ss.graph_name = s.graph_name AND ss.coordinate = s.coordinate AND ss.slot = s.slot)
   AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype ct
                    WHERE ct.graph_name = cl.graph_name AND ct.type_name = cl.named)
   -- A container with a table-bound member that is no node is refused on that member first.
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_member x
                     JOIN graphitron_tabletype xt
                       ON xt.graph_name = x.graph_name AND xt.type_name = x.member_type_name
                    WHERE x.graph_name = cl.graph_name AND x.container_name = cl.named
                      AND NOT EXISTS (SELECT 1 FROM graphitron_node xn
                                       WHERE xn.graph_name = x.graph_name
                                         AND xn.type_name = x.member_type_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                    WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate AND d.slot = s.slot
                      AND d.bound = n.bound)
