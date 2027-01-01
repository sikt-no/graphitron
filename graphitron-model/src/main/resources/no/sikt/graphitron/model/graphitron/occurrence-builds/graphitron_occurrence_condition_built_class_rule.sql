-- The class each input object only a condition, expression or getter call reaches is built into, at the
-- depth ?2: the stage's share of graphitron_occurrence_built_class, its CONDITION rows, whose SERVICE
-- rows the occurrence-producers stage writes from files of its own. At a call's parameter the class
-- the parameter takes, below it the class of the member it fills, or its parent's own class where it
-- matches no member and groups. A parameter taking the delivered map builds nothing. The parent's row
-- and the member bindings are the stored ones, the writer having staged the depth above before this
-- one and a depth's members before its classes, so both hold this reading's rows alone.
--
-- Each class of the depth ?2 only a condition, expression or getter call reaches, a row two arms state alike
-- stated once, since the stage table refuses a duplicate key.
SELECT DISTINCT r.graph_name,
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
       r.stated_by
  -- What reaches each occurrence of the depth with each class: the class a call's parameter takes,
  -- the class of the member a field fills, or its parent's own class where it groups.
  FROM (
        -- Every condition, expression or getter call's ARGUMENT fill, stated by occurrence-builds where no service
        -- call takes the same class at the landing: a condition names members by their GraphQL names, and a getter, like a service, by their bound names.
        SELECT cp.graph_name, cp.coordinate, o.depth, COALESCE(mp.element_class, mp.erased_class),
               'PARAMETER',
               CASE WHEN MIN(s.call_kind) = 'CONDITION' AND MAX(s.call_kind) = 'CONDITION'
                    THEN 'GRAPHQL' ELSE 'BOUND' END,
               cp.coordinate, 'CONDITION'
          FROM graphitron_occurrence_binding_parameter cp
          JOIN graphitron_occurrence_call_method s
            ON s.graph_name = cp.graph_name AND s.coordinate = cp.call_coordinate AND s.call = cp.call
          JOIN code_method_parameter mp
            ON mp.source_name = s.method_source_name AND mp.class_name = s.method_class_name
           AND mp.method_name = s.method_name AND mp.descriptor = s.method_descriptor
           AND mp.position = cp.position
          JOIN graphitron_occurrence o ON o.graph_name = cp.graph_name AND o.coordinate = cp.coordinate
          LEFT JOIN graphitron_argument a ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
          LEFT JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
          JOIN graphitron_type t
            ON t.graph_name = o.graph_name AND t.type_name = COALESCE(a.named_type, f.named_type)
           AND t.kind = 'INPUT_OBJECT'
         WHERE cp.graph_name = ?1 AND o.depth = ?2
           AND s.call_kind IN ('CONDITION', 'EXPRESSION', 'GETTER')
           -- A class a service call takes at the landing is stated with the service, by the stage before.
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_built_class sb
                            WHERE sb.graph_name = cp.graph_name AND sb.coordinate = cp.coordinate
                              AND sb.class_name = COALESCE(mp.element_class, mp.erased_class)
                              AND sb.stated_by = 'SERVICE')
           AND COALESCE(mp.element_class, mp.erased_class) NOT IN ('java.util.Map', 'java.lang.Object')
         GROUP BY cp.graph_name, cp.coordinate, o.depth, COALESCE(mp.element_class, mp.erased_class)
        UNION ALL
        SELECT m.graph_name, m.coordinate, o.depth, COALESCE(w.element_class, w.erased_class), 'MEMBER',
               pr.member_names, m.coordinate, pr.stated_by
          FROM graphitron_occurrence_binding_member m
          JOIN graphitron_occurrence o ON o.graph_name = m.graph_name AND o.coordinate = m.coordinate
          JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
          JOIN graphitron_type t
            ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'INPUT_OBJECT'
          -- The member bindings, staged before the classes at each depth so they hold this reading's alone.
          JOIN graphitron_occurrence_built_class pr
            ON pr.graph_name = m.graph_name AND pr.coordinate = m.parent_coordinate
           AND pr.class_name = m.class_name AND pr.stated_by = m.stated_by
          JOIN code_write_slot w
            ON w.source_name = m.slot_source_name AND w.class_name = m.class_name
           AND w.method_name = m.slot_method_name AND w.descriptor = m.slot_descriptor
           AND w.position = m.slot_position
         WHERE m.graph_name = ?1 AND o.depth = ?2 AND m.stated_by = 'CONDITION'
        UNION ALL
        -- A nested input object that is no list and fills no member groups onto its parent's class: always
        -- under a record, whose fields write columns, and under a bean where no member has its name and
        -- nothing renames it.
        SELECT o.graph_name, o.coordinate, o.depth, pr.class_name, 'GROUPING', pr.member_names, pr.built_at,
               pr.stated_by
          FROM graphitron_occurrence o
          JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
          JOIN graphitron_type t
            ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'INPUT_OBJECT'
          JOIN graphitron_occurrence_built_class pr
            ON pr.graph_name = o.graph_name AND pr.coordinate = o.parent_coordinate
         WHERE o.graph_name = ?1 AND o.depth = ?2 AND pr.stated_by = 'CONDITION'
           AND o.kind = 'INPUT_FIELD' AND NOT f.is_list
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_member m
                            WHERE m.graph_name = o.graph_name AND m.coordinate = o.coordinate
                              AND m.class_name = pr.class_name AND m.stated_by = pr.stated_by)
           AND (pr.record_table IS NOT NULL OR pr.member_names = 'GRAPHQL' OR f.bound_name = o.name)
       ) r (graph_name, coordinate, depth, class_name, declared_via, member_names, built_at, stated_by)
  -- The table the class is the generated record of, among the graph's catalog sources; a table jOOQ
  -- generated no record for answers org.jooq.Record, which is no record class.
  LEFT JOIN sql_table rc
    ON rc.record_class_fqn = r.class_name AND rc.record_class_fqn <> 'org.jooq.Record'
   AND EXISTS (SELECT 1 FROM store_graph_source gs
                WHERE gs.graph_name = r.graph_name AND gs.source_name = rc.source_name)
  -- The class by its key, the copy the graph resolves the name to, as
  -- graphitron_occurrence_source_object decides it.
  LEFT JOIN code_classpath_class cc ON cc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND cc.class_name = r.class_name
 WHERE r.graph_name = ?1
