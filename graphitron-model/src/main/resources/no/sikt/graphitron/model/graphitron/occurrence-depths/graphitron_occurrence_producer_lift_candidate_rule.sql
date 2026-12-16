-- The members of its source's class that could hand each child producer at the depth ?2 its keys,
-- found off the source claims and the sources this depth stated.
-- By name: the member the field's bound name names, returning records of the field's table, or of
-- any table where the field returns a union or an interface. The records are the target's own, its
-- key the batch's, where they are of the field's table, and its source's where they are reached from.
-- Not for a field graphitron_field_value_source states LIFT: a producer handing back the field's own
-- records makes the field their lift, never a member of them named like it.
SELECT DISTINCT p.graph_name, p.coordinate, s.source_name AS slot_source_name, s.class_name AS slot_class_name,
       s.method_name AS slot_method_name, s.descriptor AS slot_descriptor, 'NAME' AS found_by,
       et.source_name AS table_source_name, et.table_schema, et.table_name,
       CASE WHEN tt.kind IN ('INTERFACE', 'UNION') THEN 'SOURCE' ELSE 'TARGET' END AS origin
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_source_object so
    ON so.graph_name = p.graph_name AND so.coordinate = p.coordinate
  JOIN code_read_slot s
    ON s.source_name = so.class_source_ref AND s.class_name = so.class_name_ref
   AND s.slot_name = f.bound_name
  JOIN store_graph_source gs ON gs.graph_name = p.graph_name
  JOIN sql_table et ON et.source_name = gs.source_name AND et.record_class_fqn = s.element_class
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type tt ON tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
  LEFT JOIN graphitron_tabletype b ON b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name
 WHERE p.graph_name = ?1 AND o.depth = ?2 AND p.start = 'CHILD' AND p.kind IN ('SELECT', 'LOOKUP')
   AND (tt.kind IN ('INTERFACE', 'UNION')
        OR (et.source_name = b.table_source_name AND et.table_schema = b.table_schema
            AND et.table_name = b.table_name))
   AND NOT EXISTS (SELECT 1 FROM graphitron_field_value_source vs
                    WHERE vs.graph_name = f.graph_name AND vs.type_name = f.type_name
                      AND vs.field_name = f.field_name AND vs.kind = 'LIFT')
UNION ALL
-- By record: for a service, the member returning one record of the table whose records the
-- parameter its source fills takes, found by what it returns rather than by its name. The class is
-- the one its parent hands over, the object claim of least priority, and not the occurrence's
-- resolved source: a service handing back a table's records reads off its own result, and its
-- parent's object still holds its keys. The records are of the table the parameter takes, and the
-- batch holds them as its source's keys whatever the service returns.
SELECT DISTINCT p.graph_name, p.coordinate, s.source_name, s.class_name, s.method_name, s.descriptor, 'RECORD',
       kt.table_source_name, kt.table_schema, kt.table_name, 'SOURCE'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence_source_claim oc
    ON oc.graph_name = p.graph_name AND oc.coordinate = p.coordinate AND oc.kind = 'OBJECT'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_claim ob
                    WHERE ob.graph_name = oc.graph_name AND ob.coordinate = oc.coordinate
                      AND ob.kind = 'OBJECT' AND ob.priority < oc.priority)
  JOIN graphitron_occurrence_source_claim_object so
    ON so.graph_name = oc.graph_name AND so.coordinate = oc.coordinate AND so.rule = oc.rule
  -- The class as the graph resolves its name: the copy on the first entry of its classpath.
  JOIN code_classpath_class gc ON gc.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND gc.class_name = so.class_name
  JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = p.graph_name AND cm.coordinate = p.coordinate AND cm.call = 'producer'
  JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = cm.graph_name AND cp.coordinate = cm.coordinate AND cp.call = cm.call
   AND cp.fill = 'SOURCE'
  JOIN code_method_parameter mp
    ON mp.source_name = cm.method_source_name AND mp.class_name = cm.method_class_name
   AND mp.method_name = cm.method_name AND mp.descriptor = cm.method_descriptor
   AND mp.position = cp.position
  JOIN graphitron_call_parameter_table kt
    ON kt.graph_name = p.graph_name AND kt.fit = 'RECORD' AND kt.delivery IS NOT NULL
   AND kt.source_name = mp.source_name AND kt.class_name = mp.class_name
   AND kt.method_name = mp.method_name AND kt.descriptor = mp.descriptor
   AND kt.position = mp.position
  JOIN code_read_slot s
    ON s.source_name = gc.source_name AND s.class_name = gc.class_name
   AND s.element_class = mp.element_class AND s.delivery = 'DIRECT'
 WHERE p.graph_name = ?1 AND p.start = 'CHILD' AND p.kind = 'SERVICE'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence d
                WHERE d.graph_name = p.graph_name AND d.coordinate = p.coordinate AND d.depth = ?2)
