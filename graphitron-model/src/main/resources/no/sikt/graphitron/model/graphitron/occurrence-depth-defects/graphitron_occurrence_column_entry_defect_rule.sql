-- Column defect rule: the rows the occurrence-depth-defects stage writes into graphitron_entry_defect.
-- A scalar or enum field's occurrence whose spelling names no column, or several, where its path
-- lands: the occurrences the column rule takes, the element's slot (graphitron_element_slot) folded
-- by case, the SQL name before the generated one, with no candidate or more than one on the landing
-- table. A walk that stopped lands nowhere and draws only its path's defect, and a field of a type
-- with no table under a written path is a @pivot's projection or under REFERENCE_WITHOUT_TARGET_TABLE,
-- with no column to judge, and a field under a @construct reads the column its mapping names, not
-- its slot's spelling. A declaration reached
-- at several occurrences is one site, reported once, the detail the spelling. Reported at the @field
-- where one is written, since that is the spelling to fix, and at the field otherwise. Output fields
-- here: an input field writing a jOOQ record is judged on the record's table by its own arm below,
-- and one consumed any other way by what consumes it.
SELECT o.graph_name, COALESCE(da.source_name, gf.source_name) AS source_name,
       COALESCE(da.source_line, gf.source_line) AS source_line, COALESCE(da.source_column, gf.source_column) AS source_column,
       'COLUMN_UNRESOLVED' AS code, MIN(s.spelling) AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence o
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind IN ('SCALAR', 'ENUM')
  JOIN graphitron_type pt
    ON pt.graph_name = f.graph_name AND pt.type_name = f.type_name
   AND pt.kind IN ('OBJECT', 'INTERFACE')
  JOIN graphql_field_element fe
    ON fe.graph_name = o.graph_name AND fe.coordinate = o.element_coordinate
  JOIN graphql_field gf
    ON gf.graph_name = fe.graph_name AND gf.type_name = fe.type_name AND gf.field_name = fe.field_name
  LEFT JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'COLUMN'
  JOIN graphitron_element_slot s
    ON s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate AND s.position = 0
  LEFT JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'field'
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = n.graph_name AND jp.coordinate = n.coordinate
   AND jp.target_type = n.target_type
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD' AND COALESCE(jp.target_table, n.landing_table) IS NOT NULL
   -- A name starting with $ that is no sigil is FIELD_NAME_SIGIL_UNKNOWN's, raised at federation-vocabulary.
   AND NOT (LEFT(f.bound_name, 1) = '$' AND f.bound_name <> '$errors')
   AND COALESCE(da.source_line, gf.source_line) IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'EXPRESSION', 'VOUCHER', 'PIVOT'))
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name IN ('service', 'routine'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id ni
                    WHERE ni.graph_name = o.graph_name AND ni.coordinate = o.coordinate)
   -- An ID in the object a write returns is a node id, no column, the written row's or that of the row
   -- its @reference reaches: with no one node over that row's table it is NODE_ID_TARGET_UNRESOLVED or
   -- NODE_ID_TARGET_AMBIGUOUS, and one writing @field is WRITE_RESULT_HOLDS_ONLY_KEYS.
   AND NOT (f.named_type = 'ID'
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_write w
                         WHERE w.graph_name = o.graph_name AND w.coordinate = o.parent_coordinate)
            AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ts
                             WHERE ts.graph_name = f.graph_name AND ts.type_name = f.type_name))
   -- Under a @construct its mapping fills the slot, never a parent column of the slot's spelling.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphql_directive_application d
                       ON d.graph_name = po.graph_name AND d.coordinate = po.element_coordinate
                      AND d.directive_name = 'construct'
                    WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphitron_join_path_claim pc
                       ON pc.graph_name = po.graph_name AND pc.element_coordinate = po.element_coordinate
                      AND pc.claim_kind IN ('FIELD', 'REFERENCE_FOR')
                    WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type tt
                                       WHERE tt.graph_name = f.graph_name AND tt.type_name = f.type_name))
   AND NOT (cl.named IS NULL AND o.name = 'id' AND f.named_type = 'ID'
            AND (EXISTS (SELECT 1 FROM graphql_implements_interface ii
                          WHERE ii.graph_name = f.graph_name AND ii.type_name = f.type_name
                            AND ii.interface_name = 'Node')
                 OR EXISTS (SELECT 1 FROM graphitron_node nd
                             WHERE nd.graph_name = f.graph_name AND nd.type_name = f.type_name)))
   AND NOT EXISTS (SELECT 1 FROM sql_column_spelling m
                    WHERE m.source_name = COALESCE(jp.target_source_name, n.landing_source_name) AND m.table_schema = COALESCE(jp.target_schema, n.landing_schema)
                      AND m.table_name = COALESCE(jp.target_table, n.landing_table) AND m.spelling_upper = UPPER(s.spelling))
 GROUP BY o.graph_name, COALESCE(da.source_name, gf.source_name),
          COALESCE(da.source_line, gf.source_line), COALESCE(da.source_column, gf.source_column)
UNION ALL
-- A field read off an object whose class offers no member of its name, its own or the one
-- @field(name:) gives it: an object need no accessor path meets, on a class the graph resolves, with
-- no read slot of that name. A record offers its components and any other class its get and is
-- getters, so a bare accessor or a public field is no member. Only fields the parent's object is
-- read for: an errors field of a producer's outcome is filled by what the producer caught, and a field
-- with arguments, or one whose class offers only getters taking parameters, is read by such a getter,
-- judged as a call where the getter calls are written, and a jOOQ type, a tuple or any class that is a
-- jOOQ record (code_classpath_class.is_jooq_record, a generated record of any catalog among them) is
-- read through the Record API, never by its getters. A field under a @construct is no member read either:
-- its parent's mapping says what fills it. Only a class the graph knows is no record is judged:
-- one whose chain leaves what the graph reads is CLASS_SUPERTYPE_NOT_READ's where a producer hands
-- it over, and judging its getters here would be a guess. Whether the object is read is the occurrence's own read, so
-- a type also handed over as a row is judged on its object however the row reads the field. A row
-- beside an object of no class, or beside a jOOQ record of any catalog, is RESULT_SHAPES_CONFLICT's,
-- so one cause draws one code: the first is skipped below, the second is a record and never judged.
-- A declaration reached at several occurrences is one site, reported once, the detail the class.
-- Reported at the @field where one is written, since that is the name to fix, and at the field
-- otherwise.
SELECT n.graph_name, COALESCE(da.source_name, gf.source_name),
       COALESCE(da.source_line, gf.source_line), COALESCE(da.source_column, gf.source_column),
       'MEMBER_UNRESOLVED', MIN(n.start_class), 'occurrence-depth-defects'
  FROM graphitron_path_need_object n
  JOIN graphitron_occurrence o ON o.graph_name = n.graph_name AND o.coordinate = n.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_reader rd
    ON rd.graph_name = o.graph_name AND rd.coordinate = o.coordinate AND rd.reads = 'ACCESSOR'
  JOIN code_classpath_class gs ON gs.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND gs.class_name = n.start_class
  JOIN graphql_field_element fe
    ON fe.graph_name = o.graph_name AND fe.coordinate = o.element_coordinate
  JOIN graphql_field gf
    ON gf.graph_name = fe.graph_name AND gf.type_name = fe.type_name AND gf.field_name = fe.field_name
  LEFT JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'field'
 WHERE n.graph_name = ?1 AND o.kind = 'FIELD' AND COALESCE(da.source_line, gf.source_line) IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_accessor_path ap
                    WHERE ap.graph_name = n.graph_name AND ap.coordinate = n.coordinate
                      AND ap.target_type = n.target_type)
   AND NOT EXISTS (SELECT 1 FROM code_read_slot s
                    WHERE s.source_name = gs.source_name AND s.class_name = gs.class_name
                      AND s.slot_name = f.bound_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_errors_field ef
                     JOIN graphitron_occurrence_producer pp
                       ON pp.graph_name = ef.graph_name AND pp.coordinate = o.parent_coordinate
                    WHERE ef.graph_name = f.graph_name AND ef.type_name = f.type_name
                      AND ef.field_name = f.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argument a
                    WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name
                      AND a.field_name = f.field_name)
   -- A getter taking parameters the field is read by is judged as a call, at occurrence-bindings.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call gc
                    WHERE gc.graph_name = o.graph_name AND gc.coordinate = o.coordinate
                      AND gc.call = 'getter')
   AND NOT EXISTS (SELECT 1 FROM code_jooq_class j WHERE j.class_name = n.start_class)
   AND NOT EXISTS (SELECT 1 FROM code_tuple_class t WHERE t.class_name = n.start_class)
   AND gs.is_jooq_record = FALSE
   -- A pivot reads the rows its path reaches, never a member: under an object it is PIVOT_AT_ROOT's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind = 'PIVOT')
   -- A field under a @construct reads the slot its parent's mapping fills, never a member of its own
   -- name; a mapping naming no member is ARGMAPPING_PATH_UNRESOLVED's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_construct_bound cb
                    WHERE cb.graph_name = o.graph_name AND cb.coordinate = o.coordinate)
   -- A name starting with $ that is no sigil is FIELD_NAME_SIGIL_UNKNOWN's, raised at federation-vocabulary.
   AND NOT (LEFT(f.bound_name, 1) = '$' AND f.bound_name <> '$errors')
   AND NOT (EXISTS (SELECT 1 FROM graphitron_result rr
                     WHERE rr.graph_name = f.graph_name AND rr.type_name = f.type_name
                       AND rr.shape = 'ROW')
            AND NOT EXISTS (SELECT 1 FROM graphitron_result_class rc
                             WHERE rc.graph_name = f.graph_name AND rc.type_name = f.type_name))
 GROUP BY n.graph_name, COALESCE(da.source_name, gf.source_name),
          COALESCE(da.source_line, gf.source_line), COALESCE(da.source_column, gf.source_column)
UNION ALL
SELECT o.graph_name, COALESCE(da.source_name, gf.source_name),
       COALESCE(da.source_line, gf.source_line), COALESCE(da.source_column, gf.source_column),
       'COLUMN_AMBIGUOUS', MIN(s.spelling), 'occurrence-depth-defects'
  FROM graphitron_occurrence o
  JOIN graphitron_field f
    ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind IN ('SCALAR', 'ENUM')
  JOIN graphitron_type pt
    ON pt.graph_name = f.graph_name AND pt.type_name = f.type_name
   AND pt.kind IN ('OBJECT', 'INTERFACE')
  JOIN graphql_field_element fe
    ON fe.graph_name = o.graph_name AND fe.coordinate = o.element_coordinate
  JOIN graphql_field gf
    ON gf.graph_name = fe.graph_name AND gf.type_name = fe.type_name AND gf.field_name = fe.field_name
  LEFT JOIN graphitron_binding_claim cl
    ON cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
   AND cl.kind = 'COLUMN'
  JOIN graphitron_element_slot s
    ON s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate AND s.position = 0
  LEFT JOIN graphitron_directive_application_authored da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'field'
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = n.graph_name AND jp.coordinate = n.coordinate
   AND jp.target_type = n.target_type
 WHERE o.graph_name = ?1 AND o.kind = 'FIELD' AND COALESCE(jp.target_table, n.landing_table) IS NOT NULL
   AND COALESCE(da.source_line, gf.source_line) IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                    WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                      AND x.kind IN ('NODE_ID', 'FOREIGN_NODE_ID', 'EXPRESSION', 'VOUCHER', 'PIVOT'))
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application d
                    WHERE d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate
                      AND d.directive_name IN ('service', 'routine'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id ni
                    WHERE ni.graph_name = o.graph_name AND ni.coordinate = o.coordinate)
   -- An ID in the object a write returns is a node id, no column, the written row's or that of the row
   -- its @reference reaches: with no one node over that row's table it is NODE_ID_TARGET_UNRESOLVED or
   -- NODE_ID_TARGET_AMBIGUOUS, and one writing @field is WRITE_RESULT_HOLDS_ONLY_KEYS.
   AND NOT (f.named_type = 'ID'
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_write w
                         WHERE w.graph_name = o.graph_name AND w.coordinate = o.parent_coordinate)
            AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type ts
                             WHERE ts.graph_name = f.graph_name AND ts.type_name = f.type_name))
   -- Under a @construct its mapping fills the slot, never a parent column of the slot's spelling.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphql_directive_application d
                       ON d.graph_name = po.graph_name AND d.coordinate = po.element_coordinate
                      AND d.directive_name = 'construct'
                    WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphitron_join_path_claim pc
                       ON pc.graph_name = po.graph_name AND pc.element_coordinate = po.element_coordinate
                      AND pc.claim_kind IN ('FIELD', 'REFERENCE_FOR')
                    WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
                      AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type tt
                                       WHERE tt.graph_name = f.graph_name AND tt.type_name = f.type_name))
   AND NOT (cl.named IS NULL AND o.name = 'id' AND f.named_type = 'ID'
            AND (EXISTS (SELECT 1 FROM graphql_implements_interface ii
                          WHERE ii.graph_name = f.graph_name AND ii.type_name = f.type_name
                            AND ii.interface_name = 'Node')
                 OR EXISTS (SELECT 1 FROM graphitron_node nd
                             WHERE nd.graph_name = f.graph_name AND nd.type_name = f.type_name)))
   AND EXISTS (SELECT 1 FROM sql_column_spelling m
                WHERE m.source_name = COALESCE(jp.target_source_name, n.landing_source_name) AND m.table_schema = COALESCE(jp.target_schema, n.landing_schema)
                  AND m.table_name = COALESCE(jp.target_table, n.landing_table) AND m.spelling_upper = UPPER(s.spelling)
                  AND m.reach > 1)
 GROUP BY o.graph_name, COALESCE(da.source_name, gf.source_name),
          COALESCE(da.source_line, gf.source_line), COALESCE(da.source_column, gf.source_column)
UNION ALL
-- A scalar or enum input field under an input object built into a jOOQ record that binds no column of
-- the record's table, or whose spelling names several: the column the field writes is the one its
-- occurrence binds on the table the record is a row of, so a field binding none would write nothing,
-- its value lost, which a defect says rather than a build dropping it (Alf, 2026-11-16: "a defect is
-- better than a data loss"). A node id decodes into the record instead, and an input object groups
-- onto it. Reported at the @field where one is written and at the field otherwise, the detail the
-- spelling. Where the field's input object is named, by its own name or its @field, like an
-- embeddable of the record's table (Alf, 2026-11-18), the detail names the embeddable too: the
-- author likely meant the input to bind to it, which is not supported yet, and the field only groups
-- onto the record's columns. A grouping whose every field binds a column says nothing.
SELECT v.graph_name, v.source_name, v.source_line, v.source_column, v.code,
       MIN(CASE WHEN v.code = 'COLUMN_UNRESOLVED' THEN v.detail ELSE v.spelling END), 'occurrence-depth-defects'
  FROM (SELECT o.graph_name, COALESCE(da.source_name, el.source_name) AS source_name,
               COALESCE(da.source_line, el.source_line) AS source_line,
               COALESCE(da.source_column, el.source_column) AS source_column,
               s.spelling
               || COALESCE((SELECT ', under ' || MIN(po.name) || ', named like the embeddable '
                                   || MIN(tf.field_name) || ' of ' || st.table_name
                                   || ', which an input does not bind to yet'
                              FROM graphitron_occurrence po
                              LEFT JOIN graphitron_binding_claim pcl
                                ON pcl.graph_name = po.graph_name AND pcl.coordinate = po.element_coordinate
                               AND pcl.kind = 'COLUMN'
                              JOIN sql_table_field tf
                                ON tf.source_name = st.source_name AND tf.table_schema = st.table_schema
                               AND tf.table_name = st.table_name AND tf.kind = 'EMBEDDABLE'
                               AND UPPER(COALESCE(pcl.named, po.name)) IN (tf.field_name_upper, tf.jooq_name_upper)
                             WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
                               AND po.kind = 'INPUT_FIELD'), '') AS detail,
               s.spelling AS spelling,
               CASE WHEN EXISTS (SELECT 1 FROM sql_column_spelling sp
                                  WHERE sp.source_name = st.source_name AND sp.table_schema = st.table_schema
                                    AND sp.table_name = st.table_name
                                    AND sp.spelling_upper = UPPER(s.spelling) AND sp.reach > 1)
                    THEN 'COLUMN_AMBIGUOUS'
                    WHEN NOT EXISTS (SELECT 1 FROM graphitron_occurrence_column oc
                                      WHERE oc.graph_name = o.graph_name AND oc.coordinate = o.coordinate
                                        AND oc.table_source_name = st.source_name
                                        AND oc.table_schema = st.table_schema AND oc.table_name = st.table_name)
                    THEN 'COLUMN_UNRESOLVED' END AS code
          FROM graphitron_occurrence o
          JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
          JOIN graphitron_type t
            ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind IN ('SCALAR', 'ENUM')
          JOIN graphitron_occurrence_built_class pr
            ON pr.graph_name = o.graph_name AND pr.coordinate = o.parent_coordinate
          JOIN sql_table st
            ON st.source_name = pr.record_source_name AND st.table_schema = pr.record_schema
           AND st.table_name = pr.record_table
          JOIN graphql_ast_element_entry el
            ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
          JOIN graphitron_element_slot s
            ON s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate AND s.position = 0
          LEFT JOIN graphitron_directive_application_authored da
            ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
           AND da.directive_name = 'field'
         WHERE o.graph_name = ?1 AND o.kind = 'INPUT_FIELD'
           AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim x
                            WHERE x.graph_name = o.graph_name AND x.coordinate = o.element_coordinate
                              AND x.kind = 'NODE_ID')
           -- A node id with nothing written, an id at a node's table, decodes into the record too.
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id ni
                            WHERE ni.graph_name = o.graph_name AND ni.coordinate = o.coordinate)) v
 WHERE v.graph_name = ?1 AND v.code IS NOT NULL
 GROUP BY v.graph_name, v.source_name, v.source_line, v.source_column, v.code
