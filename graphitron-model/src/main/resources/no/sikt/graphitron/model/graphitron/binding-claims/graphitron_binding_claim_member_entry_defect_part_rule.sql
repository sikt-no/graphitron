-- The binding-claims stage's polymorphic @nodeId member defect, one part per row: raised once at the
-- @nodeId from the members graphitron_binding_claim_entry_defect_member_rule states, which the stage
-- stores first, each member that is no node a part of the defect's detail, in name order. A part's
-- position counts the members of its defect sorting before it.
SELECT m.graph_name, m.source_name, m.source_line, m.source_column,
       (SELECT COUNT(*) FROM graphitron_entry_defect_member o
         WHERE o.graph_name = m.graph_name AND o.source_name = m.source_name
           AND o.source_line = m.source_line AND o.source_column = m.source_column
           AND o.code = m.code AND o.stage = m.stage
           AND o.member_type_name < m.member_type_name) AS position,
       m.code AS code, 'binding-claims' AS stage, m.member_type_name AS detail
  FROM graphitron_entry_defect_member m
 WHERE m.graph_name = ?1 AND m.stage = 'binding-claims'
