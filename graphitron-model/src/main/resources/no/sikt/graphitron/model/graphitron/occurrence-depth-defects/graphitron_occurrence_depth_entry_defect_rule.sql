-- Keys and lift defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect.
-- Many keys into one, at the field: its fill takes many keys off what its parent holds, a write
-- yielding many or a member delivering a collection, and the field declares one.
SELECT DISTINCT l.graph_name, el.source_name, el.source_line, el.source_column,
       'MANY_KEYS_INTO_ONE' AS code, CAST(NULL AS VARCHAR) AS detail, 'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer_lift l
  JOIN graphitron_occurrence o ON o.graph_name = l.graph_name AND o.coordinate = l.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_ast_element_entry el
    ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE l.graph_name = ?1 AND l.arity = 'MANY' AND NOT f.is_list AND ft.wrapper_type_name IS NULL
UNION ALL
-- A field fetching its own rows under an object with no key to take off it, at the field: its
-- parent holds an object, and nothing it holds, no primary key of a record and no member returning one,
-- keys the rows the field reads. Judged only where the store has read the parent's class and its
-- members, what it holds being unknown otherwise, and a field that class offers a member for reads
-- that member's value instead, even where its type is a table's, so it fetches nothing, unless
-- graphitron_field_value_source states the field LIFT: the class is then the field's own records,
-- which the field lifts, and a member named like it is no value of the field. Not where
-- that member hands over records of another table than the field's own, multischema_b's event
-- under a field typed as multischema_a's: those are no value of the field and key nothing for it.
-- Where two members of the class could hand over the key's records, KEY_ROW_AMBIGUOUS, the detail
-- the class.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       -- Ambiguous as the fill judges it: an occurrence with more than one candidate, a candidate
       -- being one member by its whole slot key.
       CASE WHEN amb.class_name IS NOT NULL THEN 'KEY_ROW_AMBIGUOUS' ELSE 'NO_KEY_FROM_PARENT' END,
       amb.class_name, 'occurrence-depth-defects'
  FROM graphitron_producer p
  JOIN graphitron_result r
    ON r.graph_name = p.graph_name AND r.type_name = p.type_name AND r.shape = 'OBJECT'
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphql_ast_element_entry el
    ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
  LEFT JOIN (SELECT o.graph_name, o.element_coordinate, MIN(c.slot_class_name) AS class_name
               FROM graphitron_occurrence o
               JOIN graphitron_occurrence_producer_lift_candidate c
                 ON c.graph_name = o.graph_name AND c.coordinate = o.coordinate
              WHERE (SELECT COUNT(*) FROM graphitron_occurrence_producer_lift_candidate c2
                      WHERE c2.graph_name = o.graph_name AND c2.coordinate = o.coordinate) > 1
              GROUP BY o.graph_name, o.element_coordinate) amb
    ON amb.graph_name = f.graph_name AND amb.element_coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'LOOKUP'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence o
                     JOIN graphitron_occurrence_producer_lift l
                       ON l.graph_name = o.graph_name AND l.coordinate = o.coordinate
                    WHERE o.graph_name = f.graph_name AND o.element_coordinate = f.coordinate)
   -- The class as the graph resolves its name, the copy on the first entry of its classpath, as
   -- the lift's candidates read it: another entry's class of that name holds nothing of this one.
   AND EXISTS (SELECT 1 FROM graphitron_result_class rc
                  JOIN code_classpath_class gc ON gc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND gc.class_name = rc.class_name
                  JOIN code_read_slot known
                    ON known.source_name = gc.source_name AND known.class_name = gc.class_name
                WHERE rc.graph_name = p.graph_name AND rc.type_name = p.type_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_result_class rc
                     JOIN code_classpath_class gc ON gc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND gc.class_name = rc.class_name
                     JOIN code_read_slot cs
                       ON cs.source_name = gc.source_name AND cs.class_name = gc.class_name
                      AND cs.slot_name = f.bound_name
                    WHERE rc.graph_name = p.graph_name AND rc.type_name = p.type_name
                      AND NOT EXISTS (SELECT 1 FROM graphitron_field_value_source vs
                                       WHERE vs.graph_name = f.graph_name
                                         AND vs.type_name = f.type_name
                                         AND vs.field_name = f.field_name AND vs.kind = 'LIFT')
                      AND NOT EXISTS (SELECT 1 FROM store_graph_source gs
                                        JOIN sql_table et
                                          ON et.source_name = gs.source_name
                                         AND et.record_class_fqn = cs.element_class
                                        JOIN graphitron_tabletype b
                                          ON b.graph_name = f.graph_name AND b.type_name = f.named_type
                                       WHERE gs.graph_name = f.graph_name
                                         AND NOT (et.source_name = b.table_source_name
                                                  AND et.table_schema = b.table_schema
                                                  AND et.table_name = b.table_name)))
UNION ALL
-- A service under a parent holding one class of object takes its keys through the one member of that
-- class returning records of the table its source parameter collects, which
-- graphitron_occurrence_producer_lift states; where it states none, at the field's definition: NO_KEY_FROM_PARENT where no member returns
-- such a record, KEY_ROW_AMBIGUOUS where two do, the detail the class. Where none returns one but a
-- member delivers a collection of them, MANY_KEYS_INTO_ONE: a service batches one key per parent, so
-- many keys off one parent have no one answer to take, whether or not the field is a list. A
-- selection's keyless field is NO_KEY_FROM_PARENT's arm above, and one taking many keys into one
-- MANY_KEYS_INTO_ONE's.
SELECT c.graph_name, d.source_name, d.source_line, d.source_column,
       CASE WHEN c.found > 1 THEN 'KEY_ROW_AMBIGUOUS'
            WHEN c.found_many > 0 THEN 'MANY_KEYS_INTO_ONE'
            ELSE 'NO_KEY_FROM_PARENT' END,
       c.class_name, 'occurrence-depth-defects'
  FROM (SELECT p.graph_name, p.type_name, p.field_name, rc.class_name,
               (SELECT COUNT(*) FROM code_read_slot s
                 WHERE s.source_name = gc.source_name AND s.class_name = gc.class_name
                   AND s.delivery = 'DIRECT' AND s.element_class IN (
                         SELECT mp.element_class FROM code_method_parameter mp
                           JOIN graphitron_call_parameter_table kt
                             ON kt.graph_name = p.graph_name AND kt.source_name = ps.method_source_name
                            AND kt.class_name = ps.method_class_name AND kt.method_name = ps.method_name
                            AND kt.descriptor = ps.method_descriptor AND kt.position = mp.position
                            AND kt.fit = 'RECORD'
                          WHERE mp.source_name = ps.method_source_name AND mp.class_name = ps.method_class_name
                            AND mp.method_name = ps.method_name AND mp.descriptor = ps.method_descriptor
                            AND kt.delivery = 'MANY')) AS found,
               (SELECT COUNT(*) FROM code_read_slot s
                 WHERE s.source_name = gc.source_name AND s.class_name = gc.class_name
                   AND s.delivery = 'MANY' AND s.element_class IN (
                         SELECT mp.element_class FROM code_method_parameter mp
                           JOIN graphitron_call_parameter_table kt
                             ON kt.graph_name = p.graph_name AND kt.source_name = ps.method_source_name
                            AND kt.class_name = ps.method_class_name AND kt.method_name = ps.method_name
                            AND kt.descriptor = ps.method_descriptor AND kt.position = mp.position
                            AND kt.fit = 'RECORD'
                          WHERE mp.source_name = ps.method_source_name AND mp.class_name = ps.method_class_name
                            AND mp.method_name = ps.method_name AND mp.descriptor = ps.method_descriptor
                            AND kt.delivery = 'MANY')) AS found_many
          FROM graphitron_producer p
          JOIN graphitron_producer_service ps
            ON ps.graph_name = p.graph_name AND ps.type_name = p.type_name AND ps.field_name = p.field_name
          JOIN graphitron_result r
            ON r.graph_name = p.graph_name AND r.type_name = p.type_name AND r.shape = 'OBJECT'
          JOIN graphitron_result_class rc ON rc.graph_name = r.graph_name AND rc.type_name = r.type_name
          JOIN code_classpath_class gc ON gc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND gc.class_name = rc.class_name
         WHERE p.graph_name = ?1 AND (SELECT COUNT(*) FROM graphitron_result_class c2
                 WHERE c2.graph_name = r.graph_name AND c2.type_name = r.type_name) = 1
           -- Judged only where the store has read the class and its members, what it holds being
           -- unknown otherwise, as NO_KEY_FROM_PARENT's selection arm judges.
           AND EXISTS (SELECT 1 FROM code_read_slot known
                        WHERE known.source_name = gc.source_name AND known.class_name = gc.class_name)
           -- A service whose keys reach no parameter is SOURCE_PARAMETER_MISSING's, not a fill's.
           AND EXISTS (SELECT 1 FROM graphitron_call_parameter_table kt
                        WHERE kt.graph_name = p.graph_name AND kt.source_name = ps.method_source_name
                          AND kt.class_name = ps.method_class_name AND kt.method_name = ps.method_name
                          AND kt.descriptor = ps.method_descriptor
                          AND kt.fit = 'RECORD' AND kt.delivery = 'MANY')
           -- The record's own table is the key: read straight off it, so no member is wanted.
           AND NOT EXISTS (SELECT 1 FROM code_method_parameter mp
                             JOIN graphitron_call_parameter_table kt
                             ON kt.graph_name = p.graph_name AND kt.source_name = ps.method_source_name
                            AND kt.class_name = ps.method_class_name AND kt.method_name = ps.method_name
                            AND kt.descriptor = ps.method_descriptor AND kt.position = mp.position
                            AND kt.fit = 'RECORD'
                            WHERE mp.element_class = rc.class_name AND kt.delivery = 'MANY'
                              AND mp.source_name = ps.method_source_name AND mp.class_name = ps.method_class_name
                              AND mp.method_name = ps.method_name AND mp.descriptor = ps.method_descriptor)) c
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = c.graph_name AND d.type_name = c.type_name AND d.name = c.field_name
 WHERE c.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_field cf
                     JOIN graphitron_occurrence o
                       ON o.graph_name = cf.graph_name AND o.element_coordinate = cf.coordinate
                     JOIN graphitron_occurrence_producer_lift l
                       ON l.graph_name = o.graph_name AND l.coordinate = o.coordinate
                    WHERE cf.graph_name = c.graph_name AND cf.type_name = c.type_name
                      AND cf.field_name = c.field_name)
UNION ALL
-- A fill on a table with no primary key, at the field's definition: a batch is keyed by the
-- table's primary key, so there is nothing to key it by. The detail is the table.
-- One row per field however many occurrences fill it, the detail the first such table by name.
SELECT l.graph_name, d.source_name, d.source_line, d.source_column,
       'KEY_TABLE_WITHOUT_PRIMARY_KEY', MIN(l.key_table), 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer_lift l
  JOIN graphitron_occurrence o ON o.graph_name = l.graph_name AND o.coordinate = l.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE l.graph_name = ?1 AND l.key_constraint IS NULL
 GROUP BY d.graph_name, d.source_name, d.source_line, d.source_column
UNION ALL
-- A service under a table's row or an object of a known class whose method has no parameter the
-- batch's keys reach, at the field's definition: it is fetched for many parents at once, and its keys
-- have nowhere to go. The detail is the method.
SELECT DISTINCT op.graph_name, d.source_name, d.source_line, d.source_column, 'SOURCE_PARAMETER_MISSING',
       ps.method_name, 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer op
  JOIN graphitron_occurrence o ON o.graph_name = op.graph_name AND o.coordinate = op.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_producer_service ps
    ON ps.graph_name = f.graph_name AND ps.type_name = f.type_name AND ps.field_name = f.field_name
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = f.graph_name AND d.type_name = f.type_name AND d.name = f.field_name
 WHERE op.graph_name = ?1 AND op.kind = 'SERVICE' AND op.start = 'CHILD'
   -- Under a parent the batch is keyed by: a table's row, or an object of a known class. A type
   -- nothing hands a value to has no parents to batch. The object is the one the object rules claim
   -- at this occurrence, off its parent's producer or accessor path: a claim, not the source, since
   -- the field's own service record outranks it there and a table's record outranks it as a row.
   AND (EXISTS (SELECT 1 FROM graphitron_tabletype tt
                 WHERE tt.graph_name = f.graph_name AND tt.type_name = f.type_name)
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_source_claim_object co
                    WHERE co.graph_name = op.graph_name AND co.coordinate = op.coordinate)
        -- Or the table the producer's keys are filled from under a plain object, the parent the
        -- service frame keys its batch by, so every child the frame batches is held to a source.
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift pl
                    WHERE pl.graph_name = op.graph_name AND pl.coordinate = op.coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter cp
                    WHERE cp.graph_name = op.graph_name AND cp.coordinate = op.coordinate
                      AND cp.fill = 'SOURCE' AND cp.call_kind = 'SERVICE')
UNION ALL
-- A service under a parent holding an object rather than a table's row takes its keys as jOOQ rows or
-- records of the key columns alone, at the field: no row is projected under such a parent to read the
-- columns off, and reading them off a member of the object is not generated yet, so no lift is stated
-- and the call would be dropped. The detail is the declared key type.
SELECT DISTINCT p.graph_name, el.source_name, el.source_line, el.source_column,
       'SERVICE_KEY_OFF_OBJECT_UNSUPPORTED', mp.element_class, 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = p.graph_name AND cp.coordinate = p.coordinate AND cp.fill = 'SOURCE' AND cp.call_kind = 'SERVICE'
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = cp.graph_name AND cm.coordinate = cp.coordinate AND cm.call = cp.call
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor AND mp.position = cp.position
 WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND p.start = 'CHILD'
   AND REGEXP_LIKE(mp.element_class, '^org\.jooq\.(Record|Row)[0-9]+$')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift l
                    WHERE l.graph_name = p.graph_name AND l.coordinate = p.coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_field f
                WHERE f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
                  AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type tt
                                   WHERE tt.graph_name = f.graph_name AND tt.type_name = f.type_name))
UNION ALL
-- A child @service on a type with no table under which the batch has no key, no lift stated for it,
-- at the field's definition, the code by what the method takes and what the parent holds: under a
-- type nested in a table's row, no parameter taking the parents' keys (SOURCE_PARAMETER_MISSING, the
-- method), or records of another table than the row's (SERVICE_SOURCES_OTHER_TABLE, their class);
-- under an object of a class nothing in it is read off, table records as keys (NO_KEY_FROM_PARENT,
-- the class). Keys that are no table's records, or held in no container delivering many, are their
-- own codes'.
SELECT x.graph_name, d.source_name, d.source_line, d.source_column,
       CASE WHEN x.position IS NULL THEN 'SOURCE_PARAMETER_MISSING'
            WHEN x.nested THEN 'SERVICE_SOURCES_OTHER_TABLE'
            ELSE 'NO_KEY_FROM_PARENT' END,
       MIN(CASE WHEN x.position IS NULL THEN x.method_name
                WHEN x.nested THEN x.element_class
                ELSE x.parent_class END),
       'occurrence-depth-defects'
  FROM (SELECT p.graph_name, f.type_name, f.field_name, cm.method_name, cp.position, mp.element_class,
               pn.coordinate IS NOT NULL AS nested, co.class_name AS parent_class,
               EXISTS (SELECT 1 FROM graphitron_call_parameter_table kt
                        WHERE kt.graph_name = p.graph_name AND kt.source_name = cm.method_source_name
                          AND kt.class_name = cm.method_class_name AND kt.method_name = cm.method_name
                          AND kt.descriptor = cm.method_descriptor AND kt.position = cp.position
                          AND kt.fit = 'RECORD') AS records,
               mp.erased_class
          FROM graphitron_occurrence_producer p
          JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
          JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
          JOIN graphitron_occurrence_call_method cm
            ON cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate AND cm.call = 'producer'
          LEFT JOIN graphitron_occurrence_call_parameter cp
            ON cp.graph_name = cm.graph_name AND cp.coordinate = cm.coordinate AND cp.call = cm.call
           AND cp.fill = 'SOURCE' AND cp.call_kind = 'SERVICE'
          LEFT JOIN code_method_parameter mp
            ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
           AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
           AND mp.position = cp.position
          LEFT JOIN graphitron_occurrence_nesting pn
            ON pn.graph_name = o.graph_name AND pn.coordinate = o.parent_coordinate
          LEFT JOIN graphitron_occurrence_source_claim_object co
            ON co.graph_name = p.graph_name AND co.coordinate = p.coordinate
         WHERE p.graph_name = ?1 AND p.kind = 'SERVICE' AND p.start = 'CHILD'
           AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type tt
                            WHERE tt.graph_name = f.graph_name AND tt.type_name = f.type_name)
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_lift pl
                            WHERE pl.graph_name = p.graph_name AND pl.coordinate = p.coordinate)) x
  JOIN graphql_ast_field_definition_entry d
    ON d.graph_name = x.graph_name AND d.type_name = x.type_name AND d.name = x.field_name
 -- Where the stage's other arms already judge the field, a parent the object rules claim with no
 -- parameter for the keys, or a parent type holding one class the store has read, they raise it.
 WHERE x.graph_name = ?1 AND ((x.position IS NULL AND x.nested AND x.parent_class IS NULL)
    OR (x.position IS NOT NULL AND x.records
        AND x.erased_class IN ('java.util.Set', 'java.util.List', 'java.util.Collection', 'org.jooq.Result')
        AND (x.nested
             OR x.parent_class IS NOT NULL
                AND NOT EXISTS (SELECT 1 FROM graphitron_result_class rc
                                 WHERE rc.graph_name = x.graph_name AND rc.type_name = x.type_name
                                   AND EXISTS (SELECT 1 FROM code_classpath_class gc
                                                 JOIN code_read_slot known
                                                   ON known.source_name = gc.source_name
                                                  AND known.class_name = gc.class_name
                                                WHERE gc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                                                  AND gc.class_name = rc.class_name)
                                   AND (SELECT COUNT(*) FROM graphitron_result_class c2
                                         WHERE c2.graph_name = rc.graph_name
                                           AND c2.type_name = rc.type_name) = 1))))
 GROUP BY x.graph_name, d.source_name, d.source_line, d.source_column,
          CASE WHEN x.position IS NULL THEN 'SOURCE_PARAMETER_MISSING'
               WHEN x.nested THEN 'SERVICE_SOURCES_OTHER_TABLE'
               ELSE 'NO_KEY_FROM_PARENT' END
UNION ALL
-- A @routine fetched in a query of its own under a parent's table row, which its CHILD producer row
-- states (a child connection, always split, or one written with @splitQuery or @tenantFanOut), whose
-- call takes nothing off that row, at the field: the batch is keyed by the parent, and a routine none of whose parameters is bound to one of the row's
-- columns is called alike for every parent, so nothing keys its rows (Alf, 2026-11-25). Where the
-- path steps through a table before the routine, that step departs the row and keys it. The detail is
-- the parent's table.
SELECT DISTINCT op.graph_name, el.source_name, el.source_line, el.source_column,
       'NO_KEY_FROM_PARENT', pt.table_name, 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer op
  JOIN graphitron_occurrence o ON o.graph_name = op.graph_name AND o.coordinate = op.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_tabletype pt ON pt.graph_name = f.graph_name AND pt.type_name = f.type_name
  JOIN graphitron_join_path_step_routine sr
    ON sr.graph_name = op.graph_name AND sr.coordinate = op.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE op.graph_name = ?1 AND op.start = 'CHILD'
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step b
                    WHERE b.graph_name = sr.graph_name AND b.coordinate = sr.coordinate
                      AND b.target_type = sr.target_type AND b.position < sr.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_parameter sp
                    WHERE sp.graph_name = sr.graph_name AND sp.coordinate = sr.coordinate
                      AND sp.target_type = sr.target_type AND sp.position = sr.position
                      AND sp.kind = 'COLUMN')
UNION ALL
-- A field read off the rows a root field hands back, its lift's path stepping through a routine after
-- where the lift starts, at the field: the lift joins from those rows by keys, and a step calling a
-- function is not generated in it yet. The detail is the routine.
SELECT DISTINCT l.graph_name, el.source_name, el.source_line, el.source_column,
       'LIFT_THROUGH_ROUTINE_UNSUPPORTED', sr.routine_name, 'occurrence-depth-defects'
  FROM graphitron_occurrence_producer_lift l
  JOIN graphitron_occurrence o ON o.graph_name = l.graph_name AND o.coordinate = l.coordinate
  JOIN graphitron_occurrence_producer pp
    ON pp.graph_name = o.graph_name AND pp.coordinate = o.parent_coordinate AND pp.start = 'ROOT'
  JOIN graphitron_join_path_step_routine sr
    ON sr.graph_name = l.graph_name AND sr.coordinate = l.coordinate AND sr.target_type = l.path_target_type
   AND sr.position > COALESCE(l.start_position, -1)
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE l.graph_name = ?1 AND l.read = 'COLUMNS'
