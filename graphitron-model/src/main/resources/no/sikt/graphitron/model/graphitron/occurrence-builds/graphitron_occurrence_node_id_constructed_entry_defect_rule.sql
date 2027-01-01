-- Constructed node id defect rule: the rows the occurrence-builds stage writes into
-- graphitron_entry_defect. For example an argument written @nodeId(typeName: "ConstructedLanguage")
-- on a field with no @service or @condition taking it gives one NODE_ID_CONSTRUCTED_UNSUPPORTED row
-- at the @nodeId.
-- An id of a node a @construct builds that no developer code takes: no parameter or bean member it
-- lands on, and no @outbox key it is carried in. Such a node has no table, so a use that would need
-- one, a filter on the field's query, a lookup, a write, a tenant or a record, is not supported yet.
-- At the @nodeId; the detail the node type.
SELECT o.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_CONSTRUCTED_UNSUPPORTED' AS code, MIN(ct.node_type_name) AS detail,
       'occurrence-builds' AS stage
  FROM graphitron_occurrence_node_id_type_constructed ct
  JOIN graphitron_occurrence o ON o.graph_name = ct.graph_name AND o.coordinate = ct.coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'nodeId'
 WHERE ct.graph_name = ?1 AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_slot s
                    WHERE s.graph_name = ct.graph_name AND s.coordinate = ct.coordinate
                      AND s.kind IN ('PARAMETER', 'MEMBER'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing_occurrence l
                    WHERE l.graph_name = ct.graph_name AND l.landing_coordinate = ct.coordinate
                      AND l.directive_name = 'outbox')
 GROUP BY o.graph_name, da.source_name, da.source_line, da.source_column
UNION ALL
-- A field encoding such a node's id anywhere but on a type a @construct builds: the key is the slots a
-- construct fills, and a table's row or an object's member fills none. At the @nodeId; the detail the
-- node type.
SELECT cl.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_CONSTRUCTED_UNSUPPORTED', cl.named, 'occurrence-builds'
  FROM graphitron_binding_claim cl
  JOIN graphitron_node_constructed n ON n.graph_name = cl.graph_name AND n.type_name = cl.named
  JOIN graphitron_field f ON f.graph_name = cl.graph_name AND f.coordinate = cl.coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.type_name AND t.kind IN ('OBJECT', 'INTERFACE')
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate AND da.directive_name = 'nodeId'
 WHERE cl.graph_name = ?1 AND cl.kind = 'NODE_ID' AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_constructed_type ct
                    WHERE ct.graph_name = f.graph_name AND ct.type_name = f.type_name)
