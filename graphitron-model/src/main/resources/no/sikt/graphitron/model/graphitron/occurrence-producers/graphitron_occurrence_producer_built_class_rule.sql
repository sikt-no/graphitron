-- The class each input object a service, write or root routine call reaches is built into, at the
-- depth ?3: the stage's share of graphitron_occurrence_built_class, its SERVICE rows, whose CONDITION
-- rows the occurrence-builds stage writes from files of its own. At a
-- call's parameter the class the parameter takes, below it the class of the member it fills, or its
-- parent's own class where it matches no member and groups. A parameter taking the delivered map
-- builds nothing. The parent's row and the member bindings are the stored ones, the writer having
-- written a depth's members before its classes, carried with when they were written so only this
-- reading's are read.
WITH reached (graph_name, coordinate, depth, class_name, declared_via, member_names, built_at,
              parent_touched_at, stated_by) AS (
  -- Every service, write or routine call's ARGUMENT fill at the occurrence it lands on, stated with
  -- the service by occurrence-producers, which holds these calls and no condition's: the class the
  -- parameter takes, its members named by their bound names.
  SELECT cp.graph_name, cp.landing_coordinate, o.depth, COALESCE(mp.element_class, mp.erased_class),
         'PARAMETER', 'BOUND', cp.landing_coordinate, CAST(NULL AS TIMESTAMP), 'SERVICE'
    FROM graphitron_occurrence_call_parameter cp
    JOIN graphitron_occurrence_call_method s
      ON s.graph_name = cp.graph_name AND s.coordinate = cp.coordinate AND s.call = cp.call
    JOIN code_method_parameter mp
      ON mp.source_name = s.method_source_name AND mp.class_name = s.method_class_name
     AND mp.method_name = s.method_name AND mp.descriptor = s.method_descriptor
     AND mp.position = cp.position
    JOIN graphitron_occurrence o ON o.graph_name = cp.graph_name AND o.coordinate = cp.landing_coordinate
    LEFT JOIN graphitron_argument a ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
    LEFT JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
    JOIN graphitron_type t
      ON t.graph_name = o.graph_name AND t.type_name = COALESCE(a.named_type, f.named_type)
     AND t.kind = 'INPUT_OBJECT'
   WHERE cp.graph_name = ?1 AND o.depth = ?3 AND cp.fill = 'ARGUMENT'
     AND s.call_kind NOT IN ('CONDITION', 'EXPRESSION')
     AND COALESCE(mp.element_class, mp.erased_class) NOT IN ('java.util.Map', 'java.lang.Object')
   GROUP BY cp.graph_name, cp.landing_coordinate, o.depth, COALESCE(mp.element_class, mp.erased_class)
  UNION ALL
  -- A call pinning no method, a write, binds an input object against the record of the table its
  -- fill names, so that table's generated record is the class.
  SELECT cp.graph_name, cp.landing_coordinate, o.depth, st.record_class_fqn, 'PARAMETER', 'BOUND',
         cp.landing_coordinate, CAST(NULL AS TIMESTAMP), 'SERVICE'
    FROM graphitron_occurrence_call_parameter cp
    JOIN sql_table st
      ON st.source_name = cp.record_source_name AND st.table_schema = cp.record_schema
     AND st.table_name = cp.record_table
    JOIN graphitron_occurrence o ON o.graph_name = cp.graph_name AND o.coordinate = cp.landing_coordinate
   WHERE cp.graph_name = ?1 AND o.depth = ?3 AND cp.fill = 'ARGUMENT'
     AND cp.call_kind NOT IN ('CONDITION', 'EXPRESSION')
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_call_method s
                      WHERE s.graph_name = cp.graph_name AND s.coordinate = cp.coordinate
                        AND s.call = cp.call)
  UNION ALL
  SELECT m.graph_name, m.coordinate, o.depth, COALESCE(w.element_class, w.erased_class), 'MEMBER',
         pr.member_names, m.coordinate, pr.touched_at, pr.stated_by
    FROM graphitron_occurrence_binding_member m
    JOIN graphitron_occurrence o ON o.graph_name = m.graph_name AND o.coordinate = m.coordinate
    JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
    JOIN graphitron_type t
      ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'INPUT_OBJECT'
    -- The member bindings of this reading, written before the classes at each depth.
    JOIN graphitron_occurrence_built_class pr
      ON pr.graph_name = m.graph_name AND pr.coordinate = m.parent_coordinate
     AND pr.class_name = m.class_name AND pr.stated_by = m.stated_by AND pr.touched_at = m.touched_at
    JOIN code_write_slot w
      ON w.source_name = m.slot_source_name AND w.class_name = m.class_name
     AND w.method_name = m.slot_method_name AND w.descriptor = m.slot_descriptor
     AND w.position = m.slot_position
   WHERE m.graph_name = ?1 AND o.depth = ?3 AND m.stated_by = 'SERVICE'
  UNION ALL
  -- A nested input object that is no list and fills no member groups onto its parent's class: always
  -- under a record, whose fields write columns, and under a bean where no member has its name and
  -- nothing renames it.
  SELECT o.graph_name, o.coordinate, o.depth, pr.class_name, 'GROUPING', pr.member_names, pr.built_at,
         pr.touched_at, pr.stated_by
    FROM graphitron_occurrence o
    JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
    JOIN graphitron_type t
      ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'INPUT_OBJECT'
    JOIN graphitron_occurrence_built_class pr
      ON pr.graph_name = o.graph_name AND pr.coordinate = o.parent_coordinate
   WHERE o.graph_name = ?1 AND o.depth = ?3 AND pr.stated_by = 'SERVICE'
     AND o.kind = 'INPUT_FIELD' AND NOT f.is_list
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member m
                      WHERE m.graph_name = o.graph_name AND m.coordinate = o.coordinate
                        AND m.class_name = pr.class_name AND m.stated_by = pr.stated_by
                        AND m.touched_at = pr.touched_at)
     AND (pr.record_table IS NOT NULL OR pr.member_names = 'GRAPHQL' OR f.bound_name = o.name)
),
-- The table each class read is the generated record of, among the graph's catalog sources.
recorded (graph_name, record_class, source_name, table_schema, table_name) AS (
  SELECT gs.graph_name, st.record_class_fqn, MIN(st.source_name), MIN(st.table_schema), MIN(st.table_name)
    FROM store_graph_source gs
    JOIN sql_table st ON st.source_name = gs.source_name
   WHERE gs.graph_name = ?1
   GROUP BY gs.graph_name, st.record_class_fqn
)
-- Each class of the depth ?3 a service, write or routine call reaches, whose parent row, where it
-- reads one, this reading wrote.
SELECT r.graph_name,
       r.coordinate,
       r.class_name,
       r.declared_via,
       r.member_names,
       r.built_at,
       cc.source_name AS class_source_ref,
       cc.class_name AS class_name_ref,
       EXISTS (SELECT 1 FROM code_construction k
                WHERE k.source_name = cc.source_name AND k.class_name = r.class_name) AS constructible,
       rc.source_name AS record_source_name,
       rc.table_schema AS record_schema,
       rc.table_name AS record_table,
       r.stated_by,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM reached r
  LEFT JOIN recorded rc ON rc.graph_name = r.graph_name AND rc.record_class = r.class_name
  -- The class by its key, the copy the graph resolves the name to, as
  -- graphitron_occurrence_source_object decides it.
  LEFT JOIN code_graph_class cc ON cc.graph_name = r.graph_name AND cc.class_name = r.class_name
 WHERE r.graph_name = ?1 AND (r.parent_touched_at IS NULL OR r.parent_touched_at = ?2)
