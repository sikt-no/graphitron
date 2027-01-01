-- Held read defect rule: the rows the occurrence-values stage writes into graphitron_entry_defect for a
-- value read off a handed record that no read of the record alone answers
-- (graphitron_occurrence_held_read), at the field, and for a name beside a node id that is read by nothing,
-- at the @field. Once per field, whatever the occurrences.
--
-- A value or an id a path reaches from the record: what is handed over holds its own table's columns and
-- nothing of another's, and nothing reads the path for it. The id of the node the record's own foreign key
-- names is read off that key and is none of these. An id is HANDED_ID_OVER_PATH_UNSUPPORTED, the
-- detail the node's type, and any other value SCALAR_PATH. The object a write returns is judged where its
-- ids are, and an object nested in that is refused itself.
SELECT o.graph_name, el.source_name, el.source_line, el.source_column,
       CASE WHEN nid.named IS NOT NULL THEN 'HANDED_ID_OVER_PATH_UNSUPPORTED' ELSE 'SCALAR_PATH' END AS code,
       nid.named AS detail, 'occurrence-values' AS stage
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_reader rd
    ON rd.graph_name = o.graph_name AND rd.coordinate = o.coordinate AND rd.reads = 'ACCESSOR'
  JOIN graphitron_path p
    ON p.graph_name = o.graph_name AND p.coordinate = o.coordinate AND p.kind = 'JOIN' AND p.origin <> 'EMPTY'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind IN ('SCALAR', 'ENUM')
  LEFT JOIN graphitron_binding_claim nid
    ON nid.graph_name = f.graph_name AND nid.coordinate = f.coordinate AND nid.kind = 'NODE_ID'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE o.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                WHERE st.graph_name = o.graph_name AND st.coordinate = o.coordinate AND st.basis = 'HANDED')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_held_read h
                    WHERE h.graph_name = o.graph_name AND h.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_write w
                    WHERE w.graph_name = o.graph_name AND w.coordinate = o.parent_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphitron_occurrence_producer_write w
                       ON w.graph_name = po.graph_name AND w.coordinate = po.parent_coordinate
                    WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer pp
                                       WHERE pp.graph_name = po.graph_name AND pp.coordinate = po.coordinate))
 GROUP BY o.graph_name, el.source_name, el.source_line, el.source_column, nid.named
UNION ALL
-- A node id over a record of no table, where the node's key has several columns: the record is read by the
-- field's one name.
SELECT o.graph_name, el.source_name, el.source_line, el.source_column, 'MEMBER_TYPE_DISAGREES',
       MIN(so.class_name || ' holds one value under ' || f.bound_name || ', and the key of ' || nid.named
           || ' has several columns'), 'occurrence-values'
  FROM graphitron_occurrence_held_read h
  JOIN graphitron_occurrence o ON o.graph_name = h.graph_name AND o.coordinate = h.coordinate
  JOIN graphitron_occurrence_source_object so ON so.graph_name = o.graph_name AND so.coordinate = o.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_binding_claim nid
    ON nid.graph_name = f.graph_name AND nid.coordinate = f.coordinate AND nid.kind = 'NODE_ID'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE h.graph_name = ?1 AND h.answered_by = 'NAME'
   AND EXISTS (SELECT 1 FROM graphitron_node_keycolumn kc
                WHERE kc.graph_name = nid.graph_name AND kc.type_name = nid.named AND kc.position = 1)
 GROUP BY o.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A @field beside the @nodeId of an output field whose id is encoded from a row: a selected row, a record
-- held or handed over, or the slots of an object a @construct builds. The id takes its node's whole key,
-- its columns found by the node or the path, so the name gives nothing. Off any other object, a jOOQ record
-- of no table among them, the name is the member the id is encoded from, and is read. The fields of the
-- object a write returns are judged where the written rows are.
SELECT cl.graph_name, fa.source_name, fa.source_line, fa.source_column, 'NODE_ID_WITH_FIELD_NAME',
       b.name_ref, 'occurrence-values'
  FROM graphitron_binding_claim cl
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_directive_application_authored fa
    ON fa.graph_name = cl.graph_name AND fa.coordinate = cl.coordinate AND fa.directive_name = 'field'
  LEFT JOIN graphitron_ast_binding_entry b
    ON b.graph_name = fa.graph_name AND b.source_name = fa.source_name
   AND b.source_line = fa.source_line AND b.source_column = fa.source_column
 WHERE cl.graph_name = ?1 AND cl.kind IN ('NODE_ID', 'FOREIGN_NODE_ID') AND fa.source_line IS NOT NULL
   AND (EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                 WHERE st.graph_name = o.graph_name AND st.coordinate = o.coordinate)
        OR EXISTS (SELECT 1 FROM graphitron_constructed_type ct
                     JOIN graphitron_field f ON f.graph_name = ct.graph_name AND f.type_name = ct.type_name
                    WHERE f.graph_name = cl.graph_name AND f.coordinate = cl.coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_write w
                    WHERE w.graph_name = o.graph_name AND w.coordinate = o.parent_coordinate)
 GROUP BY cl.graph_name, fa.source_name, fa.source_line, fa.source_column, b.name_ref
