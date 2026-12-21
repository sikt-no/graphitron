-- Followed claim rule: the rows the occurrence-depths stage writes into graphitron_path_need_followed_claim.
-- The claim each need of an occurrence at the depth ?2 follows, one row per need a claim covers and
-- walks to. An output field's own @referenceFor naming the need's type.
SELECT n.graph_name, n.coordinate, n.target_type, rf.element_coordinate AS claim_coordinate,
       rf.target_type AS claim_target_type, 'WRITTEN' AS origin
  FROM graphitron_path_need n
  JOIN graphitron_occurrence o
    ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_join_path_claim rf
    ON rf.graph_name = f.graph_name AND rf.element_coordinate = f.coordinate
   AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = n.target_type
 WHERE n.graph_name = ?1 AND o.depth = ?2
UNION ALL
-- Else its own field claim, where it walks to the need's type: the field's target itself, or a member
-- of the single-table interface it targets. On a union or a multi-table interface it covers the
-- members and walks to none.
SELECT n.graph_name, n.coordinate, n.target_type, fc.element_coordinate, fc.target_type, 'WRITTEN'
  FROM graphitron_path_need n
  JOIN graphitron_occurrence o
    ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_join_path_claim fc
    ON fc.graph_name = f.graph_name AND fc.element_coordinate = f.coordinate
   AND fc.claim_kind = 'FIELD'
 WHERE n.graph_name = ?1 AND o.depth = ?2
   AND (fc.target_type = n.target_type
        OR EXISTS (SELECT 1 FROM graphitron_table_shaped_type it
                     JOIN graphql_implements_interface im
                       ON im.graph_name = it.graph_name AND im.interface_name = it.type_name
                    WHERE it.graph_name = fc.graph_name AND it.type_name = fc.target_type
                      AND im.type_name = n.target_type))
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim rf
                    WHERE rf.graph_name = f.graph_name AND rf.element_coordinate = f.coordinate
                      AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = n.target_type)
UNION ALL
-- Else the one claim inherited, off graphitron_path_need_inherited_claim: an interface extending
-- another overrides it, and two interfaces neither extending the other leave none, which
-- INHERITED_PATH_AMBIGUOUS reports.
SELECT i.graph_name, i.coordinate, i.target_type, MIN(i.claim_coordinate), MIN(i.claim_target_type),
       'INHERITED'
  FROM graphitron_path_need_inherited_claim i
  JOIN graphitron_occurrence o
    ON o.graph_name = i.graph_name AND o.coordinate = i.coordinate
 WHERE i.graph_name = ?1 AND o.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_path_need_inherited_claim j
                     JOIN graphql_implements_interface x
                       ON x.graph_name = j.graph_name AND x.type_name = j.interface_name
                      AND x.interface_name = i.interface_name
                    WHERE j.graph_name = i.graph_name AND j.coordinate = i.coordinate
                      AND j.target_type = i.target_type)
 GROUP BY i.graph_name, i.coordinate, i.target_type
HAVING COUNT(*) = 1
UNION ALL
-- An argument's or input field's own @referenceFor naming the need's type. Nothing is inherited at an
-- argument or input field.
SELECT n.graph_name, n.coordinate, n.target_type, rf.element_coordinate, rf.target_type, 'WRITTEN'
  FROM graphitron_path_need n
  JOIN graphitron_occurrence o
    ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
   AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
  JOIN graphitron_join_path_claim rf
    ON rf.graph_name = o.graph_name AND rf.element_coordinate = o.element_coordinate
   AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = n.target_type
 WHERE n.graph_name = ?1 AND o.depth = ?2
UNION ALL
-- Else its own @reference, matched by the element alone: that claim reaches the declared type, a
-- scalar or an input type, and not the type the need reaches.
SELECT n.graph_name, n.coordinate, n.target_type, c.element_coordinate, c.target_type, 'WRITTEN'
  FROM graphitron_path_need n
  JOIN graphitron_occurrence o
    ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
   AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
  JOIN graphitron_join_path_claim c
    ON c.graph_name = o.graph_name AND c.element_coordinate = o.element_coordinate
   AND c.claim_kind IN ('ARGUMENT', 'INPUT_FIELD')
 WHERE n.graph_name = ?1 AND o.depth = ?2
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim rf
                    WHERE rf.graph_name = o.graph_name AND rf.element_coordinate = o.element_coordinate
                      AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = n.target_type)
