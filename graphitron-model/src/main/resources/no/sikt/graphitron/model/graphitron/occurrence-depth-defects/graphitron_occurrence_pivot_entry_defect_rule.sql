-- Pivot parent defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect, at the @pivot, for a pivot whose parent is no row a statement of
-- graphitron's reads. A pivot folds an aggregate of the rows its path reaches into that row, joined on
-- its key.
--
-- Under an instance of a class there is no row at all: PIVOT_AT_ROOT, as on a root field, which the
-- path-claims stage reports, having no source to read here. Under a record a service, a write or an
-- external field handed over there is a row and its key, so the pivot is valid and not generated:
-- PIVOT_OFF_HANDED_ROW_UNSUPPORTED. A type reached both by a read and by a service is judged by the
-- occurrence that fails. Once per field and code, the detail the field.
--
-- A field another claim contends at is the CLAIMS_CONFLICT alone, and one reading a member off what a
-- write hands back is WRITE_RESULT_HOLDS_ONLY_KEYS alone.
SELECT DISTINCT p.graph_name, p.source_name, p.source_line, p.source_column,
       CASE WHEN s.kind = 'OBJECT' THEN 'PIVOT_AT_ROOT'
            ELSE 'PIVOT_OFF_HANDED_ROW_UNSUPPORTED' END AS code,
       d.coordinate AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_occurrence o
    ON o.graph_name = d.graph_name AND o.element_coordinate = d.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_occurrence_source s ON s.graph_name = o.graph_name AND s.coordinate = o.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = d.graph_name AND el.coordinate = d.coordinate
 WHERE p.graph_name = ?1
   AND (s.kind = 'OBJECT'
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                    WHERE st.graph_name = s.graph_name AND st.coordinate = s.coordinate AND st.basis = 'HANDED'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender c
                    WHERE c.graph_name = d.graph_name AND c.coordinate = d.coordinate AND c.kind <> 'PIVOT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_entry_defect w
                    WHERE w.graph_name = el.graph_name AND w.source_name = el.source_name
                      AND w.source_line = el.source_line AND w.source_column = el.source_column
                      AND w.stage = 'fetchers' AND w.code = 'WRITE_RESULT_HOLDS_ONLY_KEYS')
UNION
-- A pivot under a member of a service's object that holds a table's record, at the @pivot: the record
-- is a row handed over, as above, though the occurrence states no source for it. A member declared
-- org.jooq.Record names no table, so there is no key to read a pivot by: PIVOT_AT_ROOT.
SELECT DISTINCT p.graph_name, p.source_name, p.source_line, p.source_column,
       CASE WHEN pa.target_class_name = 'org.jooq.Record' THEN 'PIVOT_AT_ROOT'
            ELSE 'PIVOT_OFF_HANDED_ROW_UNSUPPORTED' END,
       d.coordinate, 'occurrence-depth-defects'
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_occurrence o
    ON o.graph_name = d.graph_name AND o.element_coordinate = d.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_accessor_path pa
    ON pa.graph_name = o.graph_name AND pa.coordinate = o.parent_coordinate
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source s
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate)
   AND EXISTS (SELECT 1 FROM store_graph_source gs
                 JOIN sql_table st ON st.source_name = gs.source_name
                WHERE gs.graph_name = o.graph_name AND st.record_class_fqn = pa.target_class_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender c
                    WHERE c.graph_name = d.graph_name AND c.coordinate = d.coordinate AND c.kind <> 'PIVOT')
UNION
-- The same in a plain object nested in that record, which reads its fields off it.
SELECT DISTINCT p.graph_name, p.source_name, p.source_line, p.source_column,
       CASE WHEN pa.target_class_name = 'org.jooq.Record' THEN 'PIVOT_AT_ROOT'
            ELSE 'PIVOT_OFF_HANDED_ROW_UNSUPPORTED' END,
       d.coordinate, 'occurrence-depth-defects'
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column
  JOIN graphitron_occurrence o
    ON o.graph_name = d.graph_name AND o.element_coordinate = d.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_occurrence n ON n.graph_name = o.graph_name AND n.coordinate = o.parent_coordinate
  JOIN graphitron_accessor_path pa
    ON pa.graph_name = n.graph_name AND pa.coordinate = n.parent_coordinate
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source s
                    WHERE s.graph_name = o.graph_name AND s.coordinate = o.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_accessor_path na
                    WHERE na.graph_name = n.graph_name AND na.coordinate = n.coordinate)
   AND EXISTS (SELECT 1 FROM store_graph_source gs
                 JOIN sql_table st ON st.source_name = gs.source_name
                WHERE gs.graph_name = o.graph_name AND st.record_class_fqn = pa.target_class_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender c
                    WHERE c.graph_name = d.graph_name AND c.coordinate = d.coordinate AND c.kind <> 'PIVOT')
