-- One member a polymorphic @nodeId's defect names, the rows the occurrence-builds stage writes into
-- graphitron_entry_defect_member. For example a union of two node types whose @nodeId lands on a
-- parameter taking one of their records draws a NODE_ID_SLOT_NOT_SUPERTYPE_OF_MEMBER row for the
-- other. Written under the defect the stage ?3 raised and marked in this reading, with that stage.
-- The members a polymorphic @nodeId's per-member defects name, at the @nodeId: a table-bound
-- member that is no node, and a member the id binds whose record the parameter or bean member
-- cannot take, which is a member graphitron_occurrence_node_id_shape states no shape for at the
-- slot. occurrence-builds' rule, beside the slots it judges.
-- A container id's places under a @service: a parameter of its call, or a member or record its input
-- object is built into where the root argument goes to one.
WITH container_slot (graph_name, coordinate, slot, kind, element_coordinate, container_name, landing_type,
                     slot_shape) AS (
  SELECT DISTINCT s.graph_name, s.coordinate, s.slot, s.kind, o.element_coordinate, cl.named, s.landing_class,
         s.slot_shape
    FROM graphitron_occurrence_node_id_slot s
    JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
    JOIN graphitron_binding_claim_container k
      ON k.graph_name = o.graph_name AND k.coordinate = o.element_coordinate
    JOIN graphitron_binding_claim cl
      ON cl.graph_name = k.graph_name AND cl.coordinate = k.coordinate AND cl.kind = k.kind
     AND cl.claimer = k.claimer
    LEFT JOIN graphitron_occurrence_node_id_slot_parameter sp
      ON sp.graph_name = s.graph_name AND sp.coordinate = s.coordinate AND sp.slot = s.slot
    LEFT JOIN graphitron_occurrence_call_parameter cp
      ON cp.graph_name = sp.graph_name AND cp.coordinate = sp.call_coordinate AND cp.call = sp.call
     AND cp.position = sp.position
   WHERE s.graph_name = ?1
     AND (cp.call_kind = 'SERVICE'
          OR s.kind IN ('MEMBER', 'RECORD')
             AND EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter rp
                          WHERE rp.graph_name = o.graph_name AND rp.fill = 'ARGUMENT'
                            AND rp.landing_coordinate = o.argument_coordinate
                            AND rp.call_kind = 'SERVICE'))
     AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype ct
                      WHERE ct.graph_name = cl.graph_name AND ct.type_name = cl.named)
),
member (graph_name, container_name, member_type_name, is_table, is_node) AS (
  SELECT pm.graph_name, pm.container_name, pm.member_type_name, tt.type_name IS NOT NULL,
         n.type_name IS NOT NULL
    FROM graphitron_type_member pm
    LEFT JOIN graphitron_tabletype tt
      ON tt.graph_name = pm.graph_name AND tt.type_name = pm.member_type_name
    LEFT JOIN graphitron_node n
      ON n.graph_name = pm.graph_name AND n.type_name = pm.member_type_name
   WHERE pm.graph_name = ?1
)
SELECT DISTINCT da.graph_name,
       da.source_name,
       da.source_line,
       da.source_column,
       'NODE_ID_MEMBER_NOT_NODE_TYPE' AS code,
       CAST(?3 AS VARCHAR) AS stage,
       m.member_type_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM container_slot s
  JOIN member m
    ON m.graph_name = s.graph_name AND m.container_name = s.container_name
   AND m.is_table AND NOT m.is_node
  JOIN graphitron_directive_application da
    ON da.graph_name = s.graph_name AND da.coordinate = s.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  JOIN graphitron_entry_defect d
    ON d.graph_name = da.graph_name AND d.source_name = da.source_name AND d.source_line = da.source_line
   AND d.source_column = da.source_column AND d.code = 'NODE_ID_MEMBER_NOT_NODE_TYPE' AND d.stage = ?3
   AND d.touched_at = ?2
 WHERE s.graph_name = ?1 AND da.source_line IS NOT NULL
UNION ALL
-- A member the id binds whose record the slot cannot take: no decode shape lands it there.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_SLOT_NOT_SUPERTYPE_OF_MEMBER', CAST(?3 AS VARCHAR), n.node_type_name, CAST(?2 AS TIMESTAMP)
  FROM container_slot s
  JOIN graphitron_occurrence_node_id n
    ON n.graph_name = s.graph_name AND n.coordinate = s.coordinate AND n.position = 0
  JOIN graphitron_directive_application da
    ON da.graph_name = s.graph_name AND da.coordinate = s.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  JOIN graphitron_entry_defect d
    ON d.graph_name = da.graph_name AND d.source_name = da.source_name AND d.source_line = da.source_line
   AND d.source_column = da.source_column AND d.code = 'NODE_ID_SLOT_NOT_SUPERTYPE_OF_MEMBER' AND d.stage = ?3
   AND d.touched_at = ?2
 WHERE s.graph_name = ?1 AND da.source_line IS NOT NULL AND s.kind IN ('PARAMETER', 'MEMBER') AND s.landing_type IS NOT NULL
   AND s.slot_shape <> 'MISMATCH'
   -- A container with a table-bound member that is no node is refused on that member first.
   AND NOT EXISTS (SELECT 1 FROM member x
                    WHERE x.graph_name = s.graph_name AND x.container_name = s.container_name
                      AND x.is_table AND NOT x.is_node)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                    WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate AND d.slot = s.slot
                      AND d.bound = n.bound)
