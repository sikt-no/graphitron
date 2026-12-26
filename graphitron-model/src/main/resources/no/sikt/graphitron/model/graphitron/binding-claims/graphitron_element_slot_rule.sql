-- What each field, input field and argument reads by, at the element: every element the column rule
-- and the foreign node id rules may bind, whatever type declares it, so they and the column defects
-- join one spelling rather than each restating it. Which of them an occurrence actually binds, and
-- on which table, stays theirs to judge.
-- A scalar or enum element reads one column, at position 0: its @field(name:) where a COLUMN claim
-- names one, and its own name otherwise. An output field encoding another subgraph's node id reads
-- its key columns instead, and a constructed node's own id its node's key slots, the arms below.
SELECT e.graph_name, e.coordinate, CAST(0 AS INTEGER) AS position,
       COALESCE(cl.named, f.field_name, a.argument_name) AS spelling
  FROM graphitron_element e
  LEFT JOIN graphitron_field f
    ON f.graph_name = e.graph_name AND f.coordinate = e.coordinate
  LEFT JOIN graphitron_argument a
    ON a.graph_name = e.graph_name AND a.coordinate = e.coordinate
  JOIN graphitron_type t
    ON t.graph_name = e.graph_name AND t.type_name = COALESCE(f.named_type, a.named_type)
   AND t.kind IN ('SCALAR', 'ENUM')
  LEFT JOIN graphitron_binding_claim cl
    ON cl.graph_name = e.graph_name AND cl.coordinate = e.coordinate AND cl.kind = 'COLUMN'
 WHERE e.graph_name = ?1 AND (e.element_kind IN ('FIELD', 'INPUT_FIELD', 'FIELD_ARGUMENT')
   AND NOT (e.element_kind = 'FIELD'
            AND EXISTS (SELECT 1 FROM graphitron_binding_claim x
                         WHERE x.graph_name = e.graph_name AND x.coordinate = e.coordinate
                           AND x.kind = 'FOREIGN_NODE_ID'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_constructed_node_id ci
                    WHERE ci.graph_name = e.graph_name AND ci.coordinate = e.coordinate))
UNION ALL
-- An output field claiming @nodeId(typeId:, keyColumns:) reads one slot per key column, at its
-- keyColumns position, spelled as written. The directive does not repeat, so its one application is
-- ordinal 0; a refused schema repeating it reads the first.
SELECT e.graph_name, e.coordinate, k.position, k.column_ref
  FROM graphitron_element e
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = e.graph_name AND cl.coordinate = e.coordinate AND cl.kind = 'FOREIGN_NODE_ID'
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = e.graph_name AND da.coordinate = e.coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  JOIN graphitron_ast_foreign_node_id_keycolumn_entry k
    ON k.graph_name = da.graph_name AND k.source_name = da.source_name
   AND k.application_line = da.source_line AND k.application_column = da.source_column
 WHERE e.graph_name = ?1 AND (e.element_kind = 'FIELD')
UNION ALL
-- A constructed node's own id reads its node's key slots, at their key positions, as keyColumns
-- writes them: the construct building the node fills them as it fills any slot.
SELECT ci.graph_name, ci.coordinate, ks.position, kw.spelling
  FROM graphitron_constructed_node_id ci
  JOIN graphitron_node_key_slot ks ON ks.graph_name = ci.graph_name AND ks.type_name = ci.type_name
  JOIN graphitron_node_key_written kw
    ON kw.graph_name = ks.graph_name AND kw.type_name = ks.type_name AND kw.position = ks.position
 WHERE ci.graph_name = ?1
