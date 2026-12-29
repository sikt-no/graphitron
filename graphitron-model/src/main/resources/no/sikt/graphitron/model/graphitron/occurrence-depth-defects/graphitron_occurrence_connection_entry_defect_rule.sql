-- Connection read defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect for a connection the generator pages no rows for, and for a field reading a
-- connection's own types as rows. For example a payload a @service fills with one film's record,
-- holding inventories: [Inventory!] @asConnection, gives one CONNECTION_OFF_HANDED_RECORD_UNSUPPORTED
-- row at inventories.
--
-- A connection reached by a path off one record a payload was handed, at the field. The path off the
-- record is a query graphitron owns, one page for the one record, and is not generated yet; the same
-- connection under a type with a @table is, the record's row being re-read. A path off several records,
-- and rows the result handed over itself, are CONNECTION_UNDER_HANDED_RESULT's.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'CONNECTION_OFF_HANDED_RECORD_UNSUPPORTED' AS code, CAST(NULL AS VARCHAR) AS detail,
       'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_producer_result r
    ON r.graph_name = p.graph_name AND r.coordinate = p.coordinate AND r.shape = 'CONNECTION'
  JOIN graphitron_occurrence_source_key l
    ON l.graph_name = p.graph_name AND l.coordinate = p.coordinate
   AND l.key_of = 'SOURCE' AND l.arity = 'ONE'
  JOIN graphitron_occurrence_source_table st
    ON st.graph_name = p.graph_name AND st.coordinate = p.coordinate AND st.basis = 'HANDED'
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE p.graph_name = ?1 AND p.start = 'CHILD'
   -- Rows graphitron reads itself may be paged, and the read over the tables of a union's or an
   -- interface's members pages them off a handed record too.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant pt
                    WHERE pt.graph_name = p.graph_name AND pt.coordinate = p.coordinate
                      AND pt.recognized_by = 'TABLE')
UNION ALL
-- A field reading rows of the table an edge or the page info type of the schema's connections is bound
-- to, at the field: graphitron builds both types from the page it read, so neither is read off a row,
-- and only a connection's own fields hand them over. The detail is the type.
SELECT DISTINCT o.graph_name, el.source_name, el.source_line, el.source_column,
       'CONNECTION_PART_READ_AS_ROW', f.named_type, 'occurrence-depth-defects'
  FROM graphitron_occurrence_binding_table b
  JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE b.graph_name = ?1
   AND (EXISTS (SELECT 1 FROM graphitron_edge e
                 WHERE e.graph_name = f.graph_name AND e.type_name = f.named_type)
        -- The page info type is the one a connection's pageInfo returns.
        OR EXISTS (SELECT 1 FROM graphitron_field cf
                     JOIN graphitron_connection c ON c.graph_name = cf.graph_name AND c.type_name = cf.type_name
                    WHERE cf.graph_name = f.graph_name AND cf.named_type = f.named_type
                      AND cf.field_name = 'pageInfo'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_connection c
                    WHERE c.graph_name = f.graph_name AND c.type_name = f.type_name)
