-- What each field, input field and argument's written directives claim it binds to. None of the
-- five directives repeats, so an element's one application of each is its ordinal 0; a refused
-- schema repeating one still claims once. An enum value's @field names the sort column its @order
-- reads, which binds no occurrence, and claims nothing here. Each claim is the element's own, at
-- priority 0.
-- @field(name:), the column written, where no @nodeId beside it makes the name the node id's
-- target instead.
SELECT e.graph_name, e.coordinate, 'COLUMN' AS kind, e.coordinate AS claimer, b.name_ref AS named,
       CAST(NULL AS VARCHAR) AS target_name, CAST(0 AS INTEGER) AS priority,
       'binding-claims' AS stage, da.source_name, da.source_line, da.source_column,
       e.graph_name AS element_graph_ref, e.coordinate AS element_coordinate_ref
  FROM graphitron_element e
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = e.graph_name AND da.coordinate = e.coordinate
   AND da.directive_name = 'field'
  LEFT JOIN graphitron_ast_binding_entry b
    ON b.graph_name = da.graph_name AND b.source_name = da.source_name
   AND b.source_line = da.source_line AND b.source_column = da.source_column
 WHERE e.graph_name = ?1 AND (e.element_kind IN ('FIELD', 'INPUT_FIELD', 'FIELD_ARGUMENT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application nid
                    WHERE nid.graph_name = e.graph_name AND nid.coordinate = e.coordinate
                      AND nid.directive_name = 'nodeId'))
UNION ALL
-- @nodeId naming a node of this subgraph, with the node type when one is written, and the
-- @field(name:) beside it as its target: on an output field what the id is encoded from, and on an
-- argument or an input field a name the stage's defect rule refuses.
SELECT e.graph_name, e.coordinate, 'NODE_ID', e.coordinate, n.node_type_ref, t.name_ref,
       CAST(0 AS INTEGER), 'binding-claims', da.source_name, da.source_line, da.source_column,
       e.graph_name, e.coordinate
  FROM graphitron_element e
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = e.graph_name AND da.coordinate = e.coordinate
   AND da.directive_name = 'nodeId'
  JOIN graphitron_ast_node_id_entry n
    ON n.graph_name = da.graph_name AND n.source_name = da.source_name
   AND n.source_line = da.source_line AND n.source_column = da.source_column
  LEFT JOIN graphitron_directive_application_authored fa
    ON fa.graph_name = e.graph_name AND fa.coordinate = e.coordinate
   AND fa.directive_name = 'field'
  LEFT JOIN graphitron_ast_binding_entry t
    ON t.graph_name = fa.graph_name AND t.source_name = fa.source_name
   AND t.source_line = fa.source_line AND t.source_column = fa.source_column
 WHERE e.graph_name = ?1 AND (e.element_kind IN ('FIELD', 'INPUT_FIELD', 'FIELD_ARGUMENT'))
UNION ALL
-- @nodeId naming a node another subgraph owns, by the typeId it encodes under: a kind of its own, so
-- no node id rule infers a type for it, and nothing decodes into a target. Written beside typeName:,
-- it claims beside that application's NODE_ID, and the two conflict.
SELECT e.graph_name, e.coordinate, 'FOREIGN_NODE_ID', e.coordinate, n.type_id, CAST(NULL AS VARCHAR),
       CAST(0 AS INTEGER), 'binding-claims', da.source_name, da.source_line, da.source_column,
       e.graph_name, e.coordinate
  FROM graphitron_element e
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = e.graph_name AND da.coordinate = e.coordinate
   AND da.directive_name = 'nodeId'
  JOIN graphitron_ast_foreign_node_id_entry n
    ON n.graph_name = da.graph_name AND n.source_name = da.source_name
   AND n.source_line = da.source_line AND n.source_column = da.source_column
 WHERE e.graph_name = ?1 AND (e.element_kind IN ('FIELD', 'INPUT_FIELD', 'FIELD_ARGUMENT'))
UNION ALL
-- @externalField, on an output field.
SELECT e.graph_name, e.coordinate, 'EXPRESSION', e.coordinate, CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(0 AS INTEGER), 'binding-claims', da.source_name, da.source_line,
       da.source_column, e.graph_name, e.coordinate
  FROM graphitron_element e
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = e.graph_name AND da.coordinate = e.coordinate
   AND da.directive_name = 'externalField'
 WHERE e.graph_name = ?1 AND (e.element_kind = 'FIELD')
UNION ALL
-- @construct, on an output field: its occurrence takes a value built from the parent's row through
-- the mapping, which names nothing here, graphitron_construct_slot pairing it with the slots it fills.
-- It binds no column or node id of its own, and runs nothing.
SELECT e.graph_name, e.coordinate, 'CONSTRUCT', e.coordinate, CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(0 AS INTEGER), 'binding-claims', da.source_name, da.source_line,
       da.source_column, e.graph_name, e.coordinate
  FROM graphitron_element e
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = e.graph_name AND da.coordinate = e.coordinate
   AND da.directive_name = 'construct'
 WHERE e.graph_name = ?1 AND (e.element_kind = 'FIELD')
UNION ALL
-- @pivot, on an output field: its occurrence takes an aggregate of the rows its path reaches, one per
-- slot, the columns read being graphitron_ast_pivot_entry's.
SELECT e.graph_name, e.coordinate, 'PIVOT', e.coordinate, CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(0 AS INTEGER), 'binding-claims', da.source_name, da.source_line,
       da.source_column, e.graph_name, e.coordinate
  FROM graphitron_element e
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = e.graph_name AND da.coordinate = e.coordinate
   AND da.directive_name = 'pivot'
 WHERE e.graph_name = ?1 AND (e.element_kind = 'FIELD')
UNION ALL
-- The voucher field minted on a type marked @issue or @accept: its value is the voucher, which
-- Graphitron computes on the issuing side and the representation carries on the accepting side,
-- never a column. Said to be written at the marker, since no author wrote the field.
SELECT e.graph_name, e.coordinate, 'VOUCHER', e.coordinate, CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), CAST(0 AS INTEGER), 'binding-claims', v.source_name, v.source_line,
       v.source_column, e.graph_name, e.coordinate
  FROM graphitron_element e
  JOIN graphitron_voucher_field v ON v.graph_name = e.graph_name AND v.coordinate = e.coordinate
 WHERE e.graph_name = ?1 AND (e.element_kind = 'FIELD')
