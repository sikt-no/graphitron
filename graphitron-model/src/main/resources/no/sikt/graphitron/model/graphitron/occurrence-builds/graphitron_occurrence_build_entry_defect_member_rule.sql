-- One member a polymorphic @nodeId's defect names, the rows the occurrence-builds stage writes into
-- graphitron_entry_defect_member. For example a union of two node types whose @nodeId lands on a
-- parameter taking one of their records draws a NODE_ID_SLOT_NOT_SUPERTYPE_OF_MEMBER row for the
-- other, and one filtering a table neither member reaches draws a NODE_ID_LANDS_ON_TABLE row for
-- each. Written with the stage ?2, before the stage raises the defect at the @nodeId from it.
-- A member the id binds whose record the parameter or bean member cannot take, which is a member
-- graphitron_occurrence_node_id_shape states no shape for at the slot: occurrence-builds' rule, beside
-- the slots it judges; an id's places under a @service, a @condition or a getter are the ones
-- graphitron_occurrence_node_id_slot_call states at such a call, which the stage stores first. A member that is
-- no node is binding-claims' NODE_ID_MEMBER_NOT_NODE_TYPE, raised there first.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_SLOT_NOT_SUPERTYPE_OF_MEMBER' AS code, CAST(?2 AS VARCHAR) AS stage,
       n.node_type_name AS member_type_name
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
   AND da.directive_name = 'nodeId'
 WHERE s.graph_name = ?1 AND da.source_line IS NOT NULL AND s.kind IN ('PARAMETER', 'MEMBER') AND s.landing_class IS NOT NULL
   AND s.slot_shape <> 'MISMATCH'
   -- A place under a @service, a @condition or a getter.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot_call ss
                 JOIN graphitron_occurrence_call_parameter sc
                   ON sc.graph_name = ss.graph_name AND sc.coordinate = ss.call_coordinate
                  AND sc.call = ss.call AND sc.position = ss.position
                WHERE ss.graph_name = s.graph_name AND ss.coordinate = s.coordinate AND ss.slot = s.slot
                  AND sc.call_kind IN ('SERVICE', 'CONDITION', 'GETTER'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ct
                    WHERE ct.graph_name = cl.graph_name AND ct.type_name = cl.named)
   -- A container with a member that is no node is refused on that member first.
   AND NOT EXISTS (SELECT 1 FROM graphitron_type_member x
                    WHERE x.graph_name = cl.graph_name AND x.container_name = cl.named
                      AND NOT EXISTS (SELECT 1 FROM graphitron_node xn
                                       WHERE xn.graph_name = x.graph_name
                                         AND xn.type_name = x.member_type_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                    WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate AND d.slot = s.slot
                      AND d.node_type_name = n.node_type_name)
UNION
-- A polymorphic id a read's filter compares where no member lands on any table the field reads: none
-- is on such a table, and each member's own need toward its node stopped where it starts, joined to
-- it by no key. Every member is named, NODE_ID_LANDS_ON_TABLE. A member joined to the field's table by
-- several keys is named ROUTE_AMBIGUOUS, nothing saying which key its ids are compared over. Not
-- where a path, a @condition or a @lookupKey takes the id, which a deferral or another rule judges.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column,
       CASE WHEN s.moves = 0 THEN 'NODE_ID_LANDS_ON_TABLE' ELSE 'ROUTE_AMBIGUOUS' END,
       CAST(?2 AS VARCHAR), s.target_type
  FROM graphitron_join_path_stop s
  JOIN graphitron_path_need_table n
    ON n.graph_name = s.graph_name AND n.coordinate = s.coordinate AND n.target_type = s.target_type
   AND n.rule = 'nodeIdMember'
  JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
  JOIN graphitron_occurrence fo ON fo.graph_name = o.graph_name AND fo.coordinate = o.field_coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'nodeId'
 WHERE s.graph_name = ?1 AND da.source_line IS NOT NULL
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_filter_term ft
                WHERE ft.graph_name = o.graph_name AND ft.coordinate = o.coordinate)
   -- Not where a @condition with override: true stands in for its predicate, which then answers for it.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = o.graph_name AND ov.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer fp
                    WHERE fp.graph_name = fo.graph_name AND fp.coordinate = fo.coordinate
                      AND fp.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE', 'SERVICE'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application p
                    WHERE p.graph_name = o.graph_name AND p.coordinate = o.element_coordinate
                      AND p.directive_name IN ('reference', 'referenceFor', 'condition'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence ao
                     JOIN graphitron_directive_application p
                       ON p.graph_name = ao.graph_name AND p.coordinate = ao.element_coordinate
                    WHERE ao.graph_name = o.graph_name AND ao.coordinate = o.argument_coordinate
                      AND p.directive_name = 'lookupKey')
   -- No member lands, for the first: none on the field's table, and none reached over a key.
   AND (s.moves > 0
        OR (NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_type_over_table nt
                         WHERE nt.graph_name = o.graph_name AND nt.coordinate = o.coordinate
                           AND nt.table_source_name = n.start_source_name AND nt.table_schema = n.start_schema
                           AND nt.table_name = n.start_table)
            AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_table n2
                              JOIN graphitron_path p2
                                ON p2.graph_name = n2.graph_name AND p2.coordinate = n2.coordinate
                               AND p2.target_type = n2.target_type
                             WHERE n2.graph_name = o.graph_name AND n2.coordinate = o.coordinate
                               AND n2.rule = 'nodeIdMember')
            AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_stop s2
                              JOIN graphitron_path_need_table n2
                                ON n2.graph_name = s2.graph_name AND n2.coordinate = s2.coordinate
                               AND n2.target_type = s2.target_type AND n2.rule = 'nodeIdMember'
                             WHERE s2.graph_name = o.graph_name AND s2.coordinate = o.coordinate
                               AND s2.moves > 0)))
