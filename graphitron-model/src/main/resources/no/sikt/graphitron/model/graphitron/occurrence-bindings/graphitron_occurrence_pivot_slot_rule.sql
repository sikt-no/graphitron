-- Pivot slot rule: each slot under a pivot and the token its rows are picked by, off the pivots the stage
-- has just written. With a vocabulary the token is the runtime name of the enum value named as the slot
-- is; a slot no value is named as has no row. The slot's own @field(name:) names no token: it is the
-- name the slot is read by, as on any field.
--
-- A slot is a single scalar. One claiming a value of its own, a node id for example, reads that claim
-- and no aggregate.
SELECT o.graph_name, o.coordinate, p.bound, 'PIVOT_SLOT' AS kind, v.runtime_name AS token
  FROM graphitron_occurrence_pivot p
  JOIN graphitron_occurrence po ON po.graph_name = p.graph_name AND po.coordinate = p.coordinate
  JOIN graphql_directive_application d
    ON d.graph_name = po.graph_name AND d.coordinate = po.element_coordinate AND d.directive_name = 'pivot'
   AND d.ordinal = 0
  JOIN graphitron_ast_pivot_entry a
    ON a.graph_name = d.graph_name AND a.source_name = d.source_name
   AND a.source_line = d.source_line AND a.source_column = d.source_column
  JOIN graphitron_occurrence o
    ON o.graph_name = p.graph_name AND o.parent_coordinate = p.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'SCALAR'
  JOIN graphitron_enum_value v
    ON v.graph_name = a.graph_name AND v.type_name = a.vocabulary_ref AND v.value_name = f.field_name
 WHERE p.graph_name = ?1 AND f.is_list = FALSE AND a.vocabulary_ref IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind <> 'COLUMN')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application s
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate
                      AND s.directive_name IN ('service', 'routine'))
UNION ALL
-- Without a vocabulary the slot's name is the token.
SELECT o.graph_name, o.coordinate, p.bound, 'PIVOT_SLOT' AS kind, f.field_name AS token
  FROM graphitron_occurrence_pivot p
  JOIN graphitron_occurrence po ON po.graph_name = p.graph_name AND po.coordinate = p.coordinate
  JOIN graphql_directive_application d
    ON d.graph_name = po.graph_name AND d.coordinate = po.element_coordinate AND d.directive_name = 'pivot'
   AND d.ordinal = 0
  JOIN graphitron_ast_pivot_entry a
    ON a.graph_name = d.graph_name AND a.source_name = d.source_name
   AND a.source_line = d.source_line AND a.source_column = d.source_column
  JOIN graphitron_occurrence o
    ON o.graph_name = p.graph_name AND o.parent_coordinate = p.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'SCALAR'
 WHERE p.graph_name = ?1 AND f.is_list = FALSE AND a.vocabulary_ref IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind <> 'COLUMN')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application s
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate
                      AND s.directive_name IN ('service', 'routine'))
