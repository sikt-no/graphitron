-- Held read defect rule: the rows the occurrence-values stage writes into graphitron_entry_defect for a
-- value read off a handed record that no read of the record alone answers
-- (graphitron_occurrence_held_read), at the field, and for a name beside a node id that is read by nothing,
-- at the @field, and for a field nothing reads at all. Once per field, whatever the occurrences.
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
UNION ALL
-- A field read off what its parent holds that nothing reads, at the field: no held read answers it, nothing
-- runs for it, and no rule has said why. Such are a union, a list of objects or a list of errors under a
-- jOOQ record of no table, which holds values by name and no object, and a second object nested in one.
-- So is a member of a class the graph reads no copy of, of which nothing says whether a getter or the
-- Record API reads it. What the parent is does not matter, a producer, an @externalField, a field read
-- off its own parent or one returning a union this field's type is a member of, except that a parent
-- itself read by nothing is where the report stands, so a field below it is not reported again. The
-- fields of an @error type are read off the error and those of a connection, its edges, its page info
-- and its facets off the page. One whose path leaves a handed record is the first arm's. An error an
-- earlier stage raised at the field, on what is written at it or on an element of its path names the
-- cause, as does one at the parent, unless a @service fills that, whose errors say nothing of its fields;
-- a warning names none. Under a @service or an @externalField whose reference did not resolve nothing is
-- known of what is handed over, and the reference has its own defect. Nor is anything known of a type
-- backed by a class CLASS_SUPERTYPE_NOT_READ reports, however deep the field is in the object.
SELECT o.graph_name, el.source_name, el.source_line, el.source_column, 'FIELD_WITHOUT_FETCHER',
       MIN(so.class_name), 'occurrence-values'
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence_reader rd
    ON rd.graph_name = o.graph_name AND rd.coordinate = o.coordinate AND rd.reads = 'ACCESSOR'
  JOIN graphitron_occurrence mo ON mo.graph_name = o.graph_name AND mo.coordinate = o.parent_coordinate
  JOIN graphitron_occurrence po
    ON po.graph_name = mo.graph_name
   AND po.coordinate = CASE WHEN mo.kind = 'FIELD' THEN mo.coordinate ELSE mo.parent_coordinate END
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  LEFT JOIN graphitron_occurrence_source_object so
    ON so.graph_name = o.graph_name AND so.coordinate = o.coordinate
 WHERE o.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_held_read h
                    WHERE h.graph_name = o.graph_name AND h.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                    WHERE p.graph_name = o.graph_name AND p.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_reader pr
                    WHERE pr.graph_name = po.graph_name AND pr.coordinate = po.coordinate AND pr.reads = 'ACCESSOR'
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_held_read h
                                       WHERE h.graph_name = pr.graph_name AND h.coordinate = pr.coordinate)
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer p
                                       WHERE p.graph_name = pr.graph_name AND p.coordinate = pr.coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_connection cn
                    WHERE cn.graph_name = f.graph_name AND cn.type_name = f.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field pf
                     JOIN graphitron_field_position fp
                       ON fp.graph_name = pf.graph_name AND fp.type_name = pf.type_name AND fp.field_name = pf.field_name
                    WHERE pf.graph_name = po.graph_name AND pf.coordinate = po.element_coordinate
                      AND fp.position NOT IN ('NODE', 'NODES'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application er
                    WHERE er.graph_name = f.graph_name AND er.coordinate = f.type_name
                      AND er.directive_name = 'error')
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim c
                    WHERE c.graph_name = f.graph_name AND c.coordinate = f.coordinate AND c.kind = 'CONSTRUCT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_path p
                     JOIN graphitron_occurrence_source_table st
                       ON st.graph_name = p.graph_name AND st.coordinate = p.coordinate AND st.basis = 'HANDED'
                    WHERE p.graph_name = o.graph_name AND p.coordinate = o.coordinate
                      AND p.kind = 'JOIN' AND p.origin <> 'EMPTY')
   AND NOT EXISTS (SELECT 1 FROM graphitron_entry_defect e
                     JOIN graphitron_defect_type dt ON dt.code = e.code AND dt.severity = 'error'
                    WHERE e.graph_name = el.graph_name AND e.source_name = el.source_name
                      AND e.source_line = el.source_line AND e.source_column = el.source_column
                      AND e.stage <> 'occurrence-values')
   AND NOT EXISTS (SELECT 1 FROM graphql_ast_entry w
                     JOIN graphitron_entry_defect e
                       ON e.graph_name = w.graph_name AND e.source_name = w.source_name
                      AND e.source_line = w.source_line AND e.source_column = w.source_column
                      AND e.stage <> 'occurrence-values'
                     JOIN graphitron_defect_type dt ON dt.code = e.code AND dt.severity = 'error'
                    WHERE w.graph_name = el.graph_name AND w.source_name = el.source_name
                      AND w.parent_line = el.source_line AND w.parent_column = el.source_column)
   AND NOT EXISTS (SELECT 1 FROM graphql_ast_entry w
                     JOIN graphitron_ast_reference_element_entry re
                       ON re.graph_name = w.graph_name AND re.source_name = w.source_name
                      AND re.application_line = w.source_line AND re.application_column = w.source_column
                     JOIN graphitron_entry_defect e
                       ON e.graph_name = re.graph_name AND e.source_name = re.source_name
                      AND e.source_line = re.source_line AND e.source_column = re.source_column
                      AND e.stage <> 'occurrence-values'
                     JOIN graphitron_defect_type dt ON dt.code = e.code AND dt.severity = 'error'
                    WHERE w.graph_name = el.graph_name AND w.source_name = el.source_name
                      AND w.parent_line = el.source_line AND w.parent_column = el.source_column)
   AND NOT EXISTS (SELECT 1 FROM graphql_ast_element_entry pel
                     JOIN graphql_ast_entry w
                       ON w.graph_name = pel.graph_name AND w.source_name = pel.source_name
                      AND w.parent_line = pel.source_line AND w.parent_column = pel.source_column
                     JOIN graphitron_entry_defect e
                       ON e.graph_name = w.graph_name AND e.source_name = w.source_name
                      AND e.source_line = w.source_line AND e.source_column = w.source_column
                      AND e.stage <> 'occurrence-values'
                     JOIN graphitron_defect_type dt ON dt.code = e.code AND dt.severity = 'error'
                    WHERE pel.graph_name = po.graph_name AND pel.coordinate = po.element_coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer pw
                                       WHERE pw.graph_name = po.graph_name AND pw.coordinate = po.coordinate
                                         AND pw.kind = 'SERVICE'))
   AND NOT EXISTS (SELECT 1 FROM graphql_ast_element_entry pel
                     JOIN graphitron_entry_defect e
                       ON e.graph_name = pel.graph_name AND e.source_name = pel.source_name
                      AND e.source_line = pel.source_line AND e.source_column = pel.source_column
                      AND e.stage <> 'occurrence-values'
                     JOIN graphitron_defect_type dt ON dt.code = e.code AND dt.severity = 'error'
                    WHERE pel.graph_name = po.graph_name AND pel.coordinate = po.element_coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer pw
                                       WHERE pw.graph_name = po.graph_name AND pw.coordinate = po.coordinate
                                         AND pw.kind = 'SERVICE'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_field pf
                     JOIN graphitron_occurrence_producer pw ON pw.graph_name = pf.graph_name AND pw.kind = 'SERVICE'
                    WHERE pf.graph_name = po.graph_name AND pf.coordinate = po.element_coordinate
                      AND pw.coordinate = po.coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_producer_service ps
                                       WHERE ps.graph_name = pf.graph_name AND ps.type_name = pf.type_name
                                         AND ps.field_name = pf.field_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_result_class rc
                     JOIN code_graph_classpath cp ON cp.graph_name = rc.graph_name
                     JOIN code_classpath_class k
                       ON k.classpath_id = cp.classpath_id AND k.class_name = rc.class_name AND k.is_jooq_record IS NULL
                     JOIN graphitron_entry_defect e
                       ON e.graph_name = rc.graph_name AND e.code = 'CLASS_SUPERTYPE_NOT_READ'
                    WHERE rc.graph_name = f.graph_name AND rc.type_name = f.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_code_reference cr
                    WHERE cr.graph_name = po.graph_name AND cr.coordinate = po.element_coordinate
                      AND cr.directive_name = 'externalField'
                      AND NOT EXISTS (SELECT 1 FROM graphitron_code_reference_resolution cs
                                       WHERE cs.graph_name = cr.graph_name AND cs.coordinate = cr.coordinate
                                         AND cs.directive_name = cr.directive_name AND cs.ordinal = cr.ordinal
                                         AND cs.owner = cr.owner))
 GROUP BY o.graph_name, el.source_name, el.source_line, el.source_column
