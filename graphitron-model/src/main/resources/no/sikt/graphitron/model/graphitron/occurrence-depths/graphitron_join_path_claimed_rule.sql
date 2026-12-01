-- The claim each need of an occurrence at the depth ?3 that this reading stated follows, with where
-- the need starts and lands: the needs the walk takes, each from its start.
-- An output field's needs, each with the field it is an occurrence of.
WITH need (graph_name, coordinate, target_type, element_coordinate, type_name, field_name) AS (
  SELECT n.graph_name, n.coordinate, n.target_type, f.coordinate, f.type_name, f.field_name
    FROM graphitron_path_need n
    JOIN graphitron_occurrence o
      ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate AND o.kind = 'FIELD'
    JOIN graphitron_field f
      ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
   WHERE n.graph_name = ?1 AND o.depth = ?3
),
-- An argument's or input field's needs, each with the element it is an occurrence of.
slot_need (graph_name, coordinate, target_type, element_coordinate) AS (
  SELECT n.graph_name, n.coordinate, n.target_type, o.element_coordinate
    FROM graphitron_path_need n
    JOIN graphitron_occurrence o
      ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
     AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
   WHERE n.graph_name = ?1 AND o.depth = ?3
),
-- Each claim an interface's same-named field makes for a need of an implementation: its
-- @referenceFor naming the need's type first, else its field claim where that walks to the type,
-- the type itself or a member of the single-table interface it targets. Only where the field's own
-- declaration claims nothing covering the need.
inherited (graph_name, coordinate, target_type, interface_name, claim_coordinate,
           claim_target_type) AS (
  SELECT n.graph_name, n.coordinate, n.target_type, ii.interface_name,
         COALESCE(irf.element_coordinate, ifc.element_coordinate),
         COALESCE(irf.target_type, ifc.target_type)
    FROM need n
    JOIN graphql_implements_interface ii
      ON ii.graph_name = n.graph_name AND ii.type_name = n.type_name
    JOIN graphitron_field inf
      ON inf.graph_name = ii.graph_name AND inf.type_name = ii.interface_name
     AND inf.field_name = n.field_name
    LEFT JOIN graphitron_join_path_claim irf
      ON irf.graph_name = inf.graph_name AND irf.element_coordinate = inf.coordinate
     AND irf.claim_kind = 'REFERENCE_FOR' AND irf.target_type = n.target_type
    LEFT JOIN graphitron_join_path_claim ifc
      ON ifc.graph_name = inf.graph_name AND ifc.element_coordinate = inf.coordinate
     AND ifc.claim_kind = 'FIELD'
     AND (ifc.target_type = n.target_type
          OR EXISTS (SELECT 1 FROM graphitron_tabletype it
                       JOIN graphql_implements_interface im
                         ON im.graph_name = it.graph_name AND im.interface_name = it.type_name
                      WHERE it.graph_name = ifc.graph_name AND it.type_name = ifc.target_type
                        AND im.type_name = n.target_type))
   WHERE (irf.graph_name IS NOT NULL OR ifc.graph_name IS NOT NULL)
     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim own
                      WHERE own.graph_name = n.graph_name
                        AND own.element_coordinate = n.element_coordinate
                        AND (own.claim_kind <> 'REFERENCE_FOR' OR own.target_type = n.target_type))
),
-- The claim each need follows, one row per need of an occurrence at the depth ?3 that a claim covers
-- and walks to.
claimed (graph_name, coordinate, target_type, claim_coordinate, claim_target_type, origin) AS (
  -- The field's own @referenceFor naming the need's type.
  SELECT n.graph_name, n.coordinate, n.target_type, rf.element_coordinate, rf.target_type, 'WRITTEN'
    FROM need n
    JOIN graphitron_join_path_claim rf
      ON rf.graph_name = n.graph_name AND rf.element_coordinate = n.element_coordinate
     AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = n.target_type
  UNION ALL
  -- Else its own field claim, where it walks to the need's type: the field's target itself, or a
  -- member of the single-table interface it targets. On a union or a multi-table interface it covers
  -- the members and walks to none.
  SELECT n.graph_name, n.coordinate, n.target_type, fc.element_coordinate, fc.target_type, 'WRITTEN'
    FROM need n
    JOIN graphitron_join_path_claim fc
      ON fc.graph_name = n.graph_name AND fc.element_coordinate = n.element_coordinate
     AND fc.claim_kind = 'FIELD'
   WHERE (fc.target_type = n.target_type
          OR EXISTS (SELECT 1 FROM graphitron_tabletype it
                       JOIN graphql_implements_interface im
                         ON im.graph_name = it.graph_name AND im.interface_name = it.type_name
                      WHERE it.graph_name = fc.graph_name AND it.type_name = fc.target_type
                        AND im.type_name = n.target_type))
     AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim rf
                      WHERE rf.graph_name = n.graph_name AND rf.element_coordinate = n.element_coordinate
                        AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = n.target_type)
  UNION ALL
  -- Else the one claim inherited: an interface extending another overrides it, and two interfaces
  -- neither extending the other leave none, which INHERITED_PATH_AMBIGUOUS reports.
  SELECT i.graph_name, i.coordinate, i.target_type, MIN(i.claim_coordinate),
         MIN(i.claim_target_type), 'INHERITED'
    FROM inherited i
   WHERE NOT EXISTS (SELECT 1 FROM inherited j
                       JOIN graphql_implements_interface x
                         ON x.graph_name = j.graph_name AND x.type_name = j.interface_name
                        AND x.interface_name = i.interface_name
                      WHERE j.graph_name = i.graph_name AND j.coordinate = i.coordinate
                        AND j.target_type = i.target_type)
   GROUP BY i.graph_name, i.coordinate, i.target_type
  HAVING COUNT(*) = 1
  UNION ALL
  -- An argument's or input field's own @referenceFor naming the need's type. Nothing is inherited at
  -- an argument or input field.
  SELECT s.graph_name, s.coordinate, s.target_type, rf.element_coordinate, rf.target_type, 'WRITTEN'
    FROM slot_need s
    JOIN graphitron_join_path_claim rf
      ON rf.graph_name = s.graph_name AND rf.element_coordinate = s.element_coordinate
     AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = s.target_type
  UNION ALL
  -- Else its own @reference, matched by the element alone: that claim reaches the declared type, a
  -- scalar or an input type, and not the type the need reaches.
  SELECT s.graph_name, s.coordinate, s.target_type, c.element_coordinate, c.target_type, 'WRITTEN'
    FROM slot_need s
    JOIN graphitron_join_path_claim c
      ON c.graph_name = s.graph_name AND c.element_coordinate = s.element_coordinate
     AND c.claim_kind IN ('ARGUMENT', 'INPUT_FIELD')
   WHERE NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim rf
                      WHERE rf.graph_name = s.graph_name AND rf.element_coordinate = s.element_coordinate
                        AND rf.claim_kind = 'REFERENCE_FOR' AND rf.target_type = s.target_type)
)
SELECT n.coordinate, n.target_type, n.start_source_name, n.start_schema, n.start_table,
       n.landing_source_name, n.landing_schema, n.landing_table, cr.claim_coordinate,
       cr.claim_target_type, cr.origin
  FROM graphitron_path_need_table n
  JOIN claimed cr
    ON cr.graph_name = n.graph_name AND cr.coordinate = n.coordinate AND cr.target_type = n.target_type
 WHERE n.graph_name = ?1 AND n.touched_at = ?2
