-- The member of its parent's built class each input field fills, matched on the name the parent's
-- row says: the first of the class's members by that name, in the order code_write_slot keys them.
-- A record's fields write columns, so a record's setters are no members here, however they are named.
-- The stage's share of graphitron_occurrence_binding_member, its CONDITION rows, whose SERVICE rows
-- the occurrence-producers stage writes from files of its own. The binding each row hangs under is
-- written first, from graphitron_occurrence_condition_member_binding_rule,
-- this query with the select list cut to the binding's columns.
SELECT o.graph_name,
       o.coordinate,
       pr.class_name || '#' || w.slot_name AS bound,
       'MEMBER' AS kind,
       o.parent_coordinate,
       w.source_name AS slot_source_name,
       w.method_name AS slot_method_name,
       w.descriptor AS slot_descriptor,
       w.position AS slot_position,
       pr.stated_by,
       rc.source_name AS record_source_name,
       rc.table_schema AS record_schema,
       rc.table_name AS record_table,
       rc.source_name AS record_source_ref,
       rc.table_schema AS record_schema_ref,
       rc.table_name AS record_table_ref,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_built_class pr
    ON pr.graph_name = o.graph_name AND pr.coordinate = o.parent_coordinate
  JOIN code_write_slot w
    ON w.source_name = pr.class_source_ref AND w.class_name = pr.class_name
   AND w.slot_name = CASE WHEN pr.member_names = 'GRAPHQL' THEN o.name ELSE f.bound_name END
  -- The table whose generated record the member takes, itself or as its element, among the graph's
  -- catalog sources.
  LEFT JOIN (SELECT gs.graph_name, st.record_class_fqn, MIN(st.source_name) AS source_name,
                    MIN(st.table_schema) AS table_schema, MIN(st.table_name) AS table_name
               FROM store_graph_source gs
               JOIN sql_table st ON st.source_name = gs.source_name
              WHERE gs.graph_name = ?1 AND st.record_class_fqn <> 'org.jooq.Record'
              GROUP BY gs.graph_name, st.record_class_fqn) rc
    ON rc.graph_name = o.graph_name AND rc.record_class_fqn = COALESCE(w.element_class, w.erased_class)
-- The input fields of the depth ?3 under a class only a condition or expression call builds, whose
-- parent row this reading wrote.
 WHERE o.graph_name = ?1 AND o.depth = ?3 AND pr.stated_by = 'CONDITION' AND pr.touched_at = ?2
   AND o.kind = 'INPUT_FIELD' AND pr.record_table IS NULL
   AND NOT EXISTS (SELECT 1 FROM code_write_slot w2
                    WHERE w2.source_name = w.source_name AND w2.class_name = w.class_name
                      AND w2.slot_name = w.slot_name
                      AND (w2.method_name < w.method_name
                           OR w2.method_name = w.method_name AND w2.position < w.position))
