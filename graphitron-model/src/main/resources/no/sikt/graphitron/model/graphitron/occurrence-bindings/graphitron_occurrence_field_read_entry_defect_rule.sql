-- A field of a participant a discriminator tells apart under a @service, answering an object with no
-- table of its own read down a path rather than off the row, at the field: the service's lift reads
-- each participant off the one shared row, so it is refused until such a read is generated there. A
-- nesting field, read off the row, is the lift's own; the nesting fields are this stage's.
SELECT DISTINCT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_DISCRIMINATED_OBJECT_PATH_UNSUPPORTED' AS code,
       CAST(NULL AS VARCHAR) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT DISTINCT p.graph_name, p.participant_type, p.base_source_name, p.base_schema, p.base_name
          FROM graphitron_occurrence_participant p
          JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
          JOIN graphitron_field sf ON sf.graph_name = o.graph_name AND sf.coordinate = o.element_coordinate
          JOIN graphitron_producer pr
            ON pr.graph_name = sf.graph_name AND pr.type_name = sf.type_name AND pr.field_name = sf.field_name
           AND pr.kind = 'SERVICE'
         WHERE p.recognized_by = 'DISCRIMINATOR') dp
  JOIN graphitron_field f ON f.graph_name = dp.graph_name AND f.type_name = dp.participant_type
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE el.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_tabletype tt
                    WHERE tt.graph_name = f.graph_name AND tt.type_name = f.named_type)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence no
                    WHERE no.graph_name = f.graph_name AND no.element_coordinate = f.coordinate
                      AND EXISTS (SELECT 1 FROM graphitron_occurrence_nesting ns
                                   WHERE ns.graph_name = no.graph_name AND ns.coordinate = no.coordinate)))
UNION ALL
-- A field of a participant a discriminator tells apart under a @service, answering a value read off
-- another table than the shared one, by a path of more than one step or one not departing the shared
-- table, at the field: the service's lift reads such a value through one step off the shared table
-- for that participant's rows alone, so a longer read is refused until it is generated there.
SELECT DISTINCT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SCALAR_PATH' AS code,
       CAST(NULL AS VARCHAR) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM (SELECT DISTINCT p.graph_name, p.participant_type, p.base_source_name, p.base_schema, p.base_name
          FROM graphitron_occurrence_participant p
          JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
          JOIN graphitron_field sf ON sf.graph_name = o.graph_name AND sf.coordinate = o.element_coordinate
          JOIN graphitron_producer pr
            ON pr.graph_name = sf.graph_name AND pr.type_name = sf.type_name AND pr.field_name = sf.field_name
           AND pr.kind = 'SERVICE'
         WHERE p.recognized_by = 'DISCRIMINATOR') dp
  JOIN graphitron_field f ON f.graph_name = dp.graph_name AND f.type_name = dp.participant_type
  JOIN graphitron_type t ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind <> 'OBJECT'
  JOIN graphitron_join_path jp ON jp.graph_name = f.graph_name AND jp.coordinate = f.coordinate AND jp.kind = 'JOIN'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE el.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_tabletype tt
                    WHERE tt.graph_name = f.graph_name AND tt.type_name = f.named_type)
   AND NOT (jp.target_source_name = dp.base_source_name AND jp.target_schema = dp.base_schema
            AND jp.target_table = dp.base_name)
   AND (EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                 WHERE sc.graph_name = f.graph_name AND sc.coordinate = f.coordinate AND sc.position > 0)
        OR NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column sc
                        WHERE sc.graph_name = f.graph_name AND sc.coordinate = f.coordinate AND sc.position = 0
                          AND sc.from_source_name = dp.base_source_name AND sc.from_schema = dp.base_schema
                          AND sc.from_table = dp.base_name)))
UNION ALL
-- A @service parameter filled from an argument read through a list above its last step, landing on a
-- node id, an input object, or an enum the parameter takes as its Java constant, at the value it lands
-- on: each element's value is read for a scalar, or an enum taken by its name, a String once every
-- java.util.List is peeled and nothing else, only, so the rest is refused until such a read is
-- generated. So is a parameter
-- whose containers are not a java.util.List for each list read through, since each arrives as one:
-- the store states a parameter's outer container and its first type argument, so a read through more
-- than two lists is refused too.
SELECT DISTINCT c.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SERVICE_ARGUMENT_PATH_UNSUPPORTED' AS code,
       CAST(NULL AS VARCHAR) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_call_parameter c
  JOIN graphitron_occurrence_call_method m
    ON m.graph_name = c.graph_name AND m.coordinate = c.coordinate AND m.call = c.call AND m.call_kind = 'SERVICE'
  JOIN graphitron_occurrence lo ON lo.graph_name = c.graph_name AND lo.coordinate = c.landing_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = lo.graph_name AND el.coordinate = lo.element_coordinate
  LEFT JOIN graphitron_argument la ON la.graph_name = lo.graph_name AND la.coordinate = lo.element_coordinate
  LEFT JOIN graphitron_field lf ON lf.graph_name = lo.graph_name AND lf.coordinate = lo.element_coordinate
  JOIN graphitron_type lt ON lt.graph_name = lo.graph_name AND lt.type_name = COALESCE(la.named_type, lf.named_type)
 WHERE c.graph_name = ?1 AND (c.fill = 'ARGUMENT'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step st
                WHERE st.graph_name = c.graph_name AND st.coordinate = c.landing_coordinate AND st.is_list
                  AND st.depth < (SELECT MAX(st2.depth) FROM graphitron_occurrence_argument_step st2
                                   WHERE st2.graph_name = st.graph_name AND st2.coordinate = st.coordinate))
   AND (EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                 WHERE n.graph_name = c.graph_name AND n.coordinate = c.landing_coordinate)
        OR NOT (lt.kind = 'SCALAR'
                OR lt.kind = 'ENUM'
                   AND EXISTS (SELECT 1 FROM code_method_parameter mp
                                WHERE mp.source_name = m.method_source_name AND mp.class_name = m.method_class_name
                                  AND mp.method_name = m.method_name AND mp.descriptor = m.method_descriptor
                                  AND mp.position = c.position AND mp.list_element_class = 'java.lang.String'))
        OR EXISTS (SELECT 1 FROM code_method_parameter mp
                    WHERE mp.source_name = m.method_source_name AND mp.class_name = m.method_class_name
                      AND mp.method_name = m.method_name AND mp.descriptor = m.method_descriptor
                      AND mp.position = c.position
                      AND (mp.erased_class IS DISTINCT FROM 'java.util.List'
                           OR mp.first_argument_class IS DISTINCT FROM 'java.util.List'
                              AND EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step st
                                           WHERE st.graph_name = c.graph_name AND st.coordinate = c.landing_coordinate
                                             AND st.is_list
                                             AND st.depth < (SELECT MAX(st2.depth) FROM graphitron_occurrence_argument_step st2
                                                              WHERE st2.graph_name = st.graph_name
                                                                AND st2.coordinate = st.coordinate)
                                           GROUP BY st.graph_name, st.coordinate HAVING COUNT(*) > 1)
                           OR EXISTS (SELECT 1 FROM graphitron_occurrence_argument_step st
                                       WHERE st.graph_name = c.graph_name AND st.coordinate = c.landing_coordinate
                                         AND st.is_list
                                         AND st.depth < (SELECT MAX(st2.depth) FROM graphitron_occurrence_argument_step st2
                                                          WHERE st2.graph_name = st.graph_name
                                                            AND st2.coordinate = st.coordinate)
                                       GROUP BY st.graph_name, st.coordinate HAVING COUNT(*) > 2)))))
UNION ALL
-- An output field of a generated scalar reading a column jOOQ binds to another class than a string,
-- at the field: the field hands back the stored text as it is, and such a column holds none. Only a
-- column read is judged; a field a call answers reads no column. A declaration reached at several
-- occurrences or landings is one site, reported once, the detail the column's class.
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'GENERATED_SCALAR_COLUMN_NOT_TEXT' AS code,
       MIN(sc.binding_type) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_column c
  JOIN graphitron_occurrence o
    ON o.graph_name = c.graph_name AND o.coordinate = c.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_scalar_class gs
    ON gs.graph_name = f.graph_name AND gs.type_name = f.named_type AND gs.source = 'GENERATED'
  JOIN sql_column sc
    ON sc.source_name = c.table_source_name AND sc.table_schema = c.table_schema
   AND sc.table_name = c.table_name AND sc.column_name = c.column_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE el.graph_name = ?1 AND (sc.binding_type <> 'java.lang.String')
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A participant whose projection reads the session, fetched by graphitron's own read of an interface
-- or union: told apart by its table, however few others there are, or by a discriminator. That read
-- selects the participant's projection without the statement's connection, so it is refused at the
-- field reaching it until the connection is handed over there. A @service's lift hands it over, and a
-- node fetcher's participants are read by the entity dispatch, which the entity key stage refuses at
-- the type. A field reaching several such participants is one site, the detail the first by name.
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'SESSION_PROJECTION_PATH_UNSUPPORTED' AS code,
       MIN(p.participant_type) AS detail,
       'occurrence-bindings' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_participant p
  JOIN graphitron_tabletype_session ts ON ts.graph_name = p.graph_name AND ts.type_name = p.participant_type
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE el.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer pr
                    WHERE pr.graph_name = o.graph_name AND pr.coordinate = o.coordinate
                      AND pr.kind = 'SERVICE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_node pn
                    WHERE pn.graph_name = o.graph_name AND pn.coordinate = o.coordinate))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
