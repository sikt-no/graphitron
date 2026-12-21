-- Inherited claim rule: the rows the occurrence-depths stage writes into graphitron_path_need_inherited_claim.
-- For each need of an output field's occurrence at the depth ?2, each claim an interface its type
-- implements makes for it through the interface's same-named field: its @referenceFor naming the
-- need's type first, else its field claim where that walks to the type, the type itself or a member
-- of the single-table interface it targets. Only where the field's own declaration claims nothing
-- covering the need.
SELECT n.graph_name, n.coordinate, n.target_type, ii.interface_name,
       COALESCE(irf.element_coordinate, ifc.element_coordinate) AS claim_coordinate,
       COALESCE(irf.target_type, ifc.target_type) AS claim_target_type
  FROM graphitron_path_need n
  JOIN graphitron_occurrence o
    ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_implements_interface ii
    ON ii.graph_name = f.graph_name AND ii.type_name = f.type_name
  JOIN graphitron_field inf
    ON inf.graph_name = ii.graph_name AND inf.type_name = ii.interface_name
   AND inf.field_name = f.field_name
  LEFT JOIN graphitron_join_path_claim irf
    ON irf.graph_name = inf.graph_name AND irf.element_coordinate = inf.coordinate
   AND irf.claim_kind = 'REFERENCE_FOR' AND irf.target_type = n.target_type
  LEFT JOIN graphitron_join_path_claim ifc
    ON ifc.graph_name = inf.graph_name AND ifc.element_coordinate = inf.coordinate
   AND ifc.claim_kind = 'FIELD'
   AND (ifc.target_type = n.target_type
        OR EXISTS (SELECT 1 FROM graphitron_table_shaped_type it
                     JOIN graphql_implements_interface im
                       ON im.graph_name = it.graph_name AND im.interface_name = it.type_name
                    WHERE it.graph_name = ifc.graph_name AND it.type_name = ifc.target_type
                      AND im.type_name = n.target_type))
 WHERE n.graph_name = ?1 AND o.depth = ?2
   AND (irf.graph_name IS NOT NULL OR ifc.graph_name IS NOT NULL)
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_claim own
                    WHERE own.graph_name = f.graph_name
                      AND own.element_coordinate = f.coordinate
                      AND (own.claim_kind <> 'REFERENCE_FOR' OR own.target_type = n.target_type))
