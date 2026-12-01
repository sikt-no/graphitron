-- List element defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_occurrence_list_element_defect, which its defect rule groups to the declaration.
-- An input-field occurrence read per element of a list a filter compares: it is a row input, and its
-- argument is not a @lookupKey, whose fields are the lookup's key.
WITH element (graph_name, coordinate, element_coordinate) AS (
  SELECT DISTINCT o.graph_name, o.coordinate, o.element_coordinate
    FROM graphitron_occurrence_list_element le
    JOIN graphitron_occurrence o ON o.graph_name = le.graph_name AND o.coordinate = le.coordinate
    JOIN graphitron_occurrence_row_input ri ON ri.graph_name = o.graph_name AND ri.coordinate = o.coordinate
    JOIN graphitron_occurrence ao ON ao.graph_name = o.graph_name AND ao.coordinate = o.argument_coordinate
   WHERE le.graph_name = ?1
     AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application k
                      WHERE k.graph_name = ao.graph_name AND k.coordinate = ao.element_coordinate
                        AND k.directive_name = 'lookupKey')
)
-- It carries @condition, whose value would be read through the list as one object.
SELECT e.graph_name, e.coordinate, 'LIST_ELEMENT_CONDITION' AS code, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM element e
 WHERE e.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_directive_application c
                WHERE c.graph_name = e.graph_name AND c.coordinate = e.element_coordinate
                  AND c.directive_name = 'condition')
UNION ALL
-- It is a node id, whose decoded key a cell of plain values cannot hold.
-- Under an override on the list or above it the condition owns the list, which is then not
-- compared as rows; only a @condition inside an element is still refused there.
SELECT e.graph_name, e.coordinate, 'LIST_ELEMENT_NODE_ID', CAST(?2 AS TIMESTAMP)
  FROM element e
 WHERE e.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_list_element ol
                    JOIN graphitron_occurrence_overridden ov
                      ON ov.graph_name = ol.graph_name AND ov.coordinate = ol.list_coordinate
                   WHERE ol.graph_name = e.graph_name AND ol.coordinate = e.coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                WHERE n.graph_name = e.graph_name AND n.coordinate = e.coordinate)
UNION ALL
-- It is itself a list, and one cell holds one value.
SELECT e.graph_name, e.coordinate, 'LIST_ELEMENT_NOT_ONE_VALUE', CAST(?2 AS TIMESTAMP)
  FROM element e
 WHERE e.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_list_element ol
                    JOIN graphitron_occurrence_overridden ov
                      ON ov.graph_name = ol.graph_name AND ov.coordinate = ol.list_coordinate
                   WHERE ol.graph_name = e.graph_name AND ol.coordinate = e.coordinate)
   AND EXISTS (SELECT 1 FROM graphitron_field f
                WHERE f.graph_name = e.graph_name AND f.coordinate = e.element_coordinate AND f.is_list)
UNION ALL
-- Two fields of one list's element reaching their columns over different paths, at each: the element
-- is compared as one row inside one EXISTS over the path its fields share, so fields landing on other
-- tables, or by other steps, are not compared yet. A step differs by the table it reaches, the column
-- pairs it joins on or the condition method it joins by. Compared per type the list's needs reach,
-- each element field reaching what its parent reaches, so a list under a field over several tables
-- compares its fields on each table apart. A field under an override is not compared.
SELECT DISTINCT e.graph_name, e.coordinate, 'LIST_ELEMENT_PATHS_DIFFER', CAST(?2 AS TIMESTAMP)
  FROM element e
  JOIN graphitron_occurrence_list_element l1 ON l1.graph_name = e.graph_name AND l1.coordinate = e.coordinate
  JOIN graphitron_occurrence_list_element l2
    ON l2.graph_name = l1.graph_name AND l2.list_coordinate = l1.list_coordinate AND l2.coordinate <> l1.coordinate
  JOIN graphitron_path_need_table n1 ON n1.graph_name = e.graph_name AND n1.coordinate = e.coordinate
  JOIN graphitron_path_need_table n2
    ON n2.graph_name = l2.graph_name AND n2.coordinate = l2.coordinate AND n2.target_type = n1.target_type
  LEFT JOIN graphitron_join_path j1
    ON j1.graph_name = n1.graph_name AND j1.coordinate = n1.coordinate AND j1.target_type = n1.target_type
  LEFT JOIN graphitron_join_path j2
    ON j2.graph_name = n2.graph_name AND j2.coordinate = n2.coordinate AND j2.target_type = n2.target_type
  JOIN graphitron_occurrence_column c1
    ON c1.graph_name = e.graph_name AND c1.coordinate = e.coordinate
   AND c1.table_source_name = COALESCE(j1.target_source_name, n1.landing_source_name)
   AND c1.table_schema = COALESCE(j1.target_schema, n1.landing_schema)
   AND c1.table_name = COALESCE(j1.target_table, n1.landing_table)
  JOIN graphitron_occurrence_column c2
    ON c2.graph_name = l2.graph_name AND c2.coordinate = l2.coordinate
   AND c2.table_source_name = COALESCE(j2.target_source_name, n2.landing_source_name)
   AND c2.table_schema = COALESCE(j2.target_schema, n2.landing_schema)
   AND c2.table_name = COALESCE(j2.target_table, n2.landing_table)
 WHERE e.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = l1.graph_name AND ov.coordinate = l1.list_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = e.graph_name AND ov.coordinate = e.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_overridden ov
                    WHERE ov.graph_name = l2.graph_name AND ov.coordinate = l2.coordinate)
   AND (c1.table_source_name <> c2.table_source_name OR c1.table_schema <> c2.table_schema
        OR c1.table_name <> c2.table_name
        OR EXISTS (SELECT 1 FROM graphitron_join_path_step s1
                    WHERE s1.graph_name = n1.graph_name AND s1.coordinate = n1.coordinate
                      AND s1.target_type = n1.target_type
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s2
                                       WHERE s2.graph_name = n2.graph_name AND s2.coordinate = n2.coordinate
                                         AND s2.target_type = n2.target_type
                                         AND s2.position = s1.position AND s2.to_source_name = s1.to_source_name
                                         AND s2.to_schema = s1.to_schema AND s2.to_table = s1.to_table))
        OR EXISTS (SELECT 1 FROM graphitron_join_path_step s2
                    WHERE s2.graph_name = n2.graph_name AND s2.coordinate = n2.coordinate
                      AND s2.target_type = n2.target_type
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step s1
                                       WHERE s1.graph_name = n1.graph_name AND s1.coordinate = n1.coordinate
                                         AND s1.target_type = n1.target_type AND s1.position = s2.position))
        OR EXISTS (SELECT 1 FROM graphitron_join_path_step_column k1
                    WHERE k1.graph_name = n1.graph_name AND k1.coordinate = n1.coordinate
                      AND k1.target_type = n1.target_type
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column k2
                                       WHERE k2.graph_name = n2.graph_name AND k2.coordinate = n2.coordinate
                                         AND k2.target_type = n2.target_type AND k2.position = k1.position
                                         AND k2.ordinal = k1.ordinal AND k2.from_column = k1.from_column
                                         AND k2.to_column = k1.to_column))
        OR EXISTS (SELECT 1 FROM graphitron_join_path_step_column k2
                    WHERE k2.graph_name = n2.graph_name AND k2.coordinate = n2.coordinate
                      AND k2.target_type = n2.target_type
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_column k1
                                       WHERE k1.graph_name = n1.graph_name AND k1.coordinate = n1.coordinate
                                         AND k1.target_type = n1.target_type AND k1.position = k2.position
                                         AND k1.ordinal = k2.ordinal AND k1.from_column = k2.from_column
                                         AND k1.to_column = k2.to_column))
        OR EXISTS (SELECT 1 FROM graphitron_join_path_step_method m1
                    WHERE m1.graph_name = n1.graph_name AND m1.coordinate = n1.coordinate
                      AND m1.target_type = n1.target_type
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_method m2
                                       WHERE m2.graph_name = n2.graph_name AND m2.coordinate = n2.coordinate
                                         AND m2.target_type = n2.target_type AND m2.position = m1.position
                                         AND m2.method_class_name = m1.method_class_name
                                         AND m2.method_name = m1.method_name
                                         AND m2.method_descriptor = m1.method_descriptor))
        OR EXISTS (SELECT 1 FROM graphitron_join_path_step_method m2
                    WHERE m2.graph_name = n2.graph_name AND m2.coordinate = n2.coordinate
                      AND m2.target_type = n2.target_type
                      AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_method m1
                                       WHERE m1.graph_name = n1.graph_name AND m1.coordinate = n1.coordinate
                                         AND m1.target_type = n1.target_type AND m1.position = m2.position
                                         AND m1.method_class_name = m2.method_class_name
                                         AND m1.method_name = m2.method_name
                                         AND m1.method_descriptor = m2.method_descriptor)))
UNION ALL
-- A @condition with a parameter filled from a row input read per element of a list the condition is
-- not itself read under: the list field's own, or the field's reaching through it. One call has no
-- single value for it.
SELECT DISTINCT c.graph_name, c.coordinate, 'LIST_CONDITION_BELOW_LIST', CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_condition c
  JOIN graphitron_occurrence_call_parameter p
    ON p.graph_name = c.graph_name AND p.coordinate = c.coordinate AND p.call = c.call
   AND p.fill = 'ARGUMENT'
  JOIN graphitron_occurrence_list_element le
    ON le.graph_name = p.graph_name AND le.coordinate = p.landing_coordinate
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_list_element own
                    WHERE own.graph_name = c.graph_name AND own.coordinate = c.coordinate
                      AND own.list_coordinate = le.list_coordinate)
 WHERE c.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_occurrence_row_input ri
                WHERE ri.graph_name = p.graph_name AND ri.coordinate = p.landing_coordinate)
