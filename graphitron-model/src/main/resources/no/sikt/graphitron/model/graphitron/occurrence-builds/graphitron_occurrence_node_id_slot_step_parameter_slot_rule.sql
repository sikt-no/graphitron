-- The routine step parameter a node id lands on: one row per step parameter a written pair binds from
-- a node id. For example Actor.filmsOf(ref:) under @routine(name: "films_for_actor", argMapping:
-- "pActorId: ref.actor_id") lands on the step's pActorId parameter.
-- A routine step's parameter a written pair binds from a node id: the class is the binding type the
-- catalog states at the step routine's parameter position, as a root routine's is, one value or an
-- array of them as its container says, naming no declared type. Only argument parameters have a pair, so only they
-- have a slot.
-- The slot each is, written into graphitron_occurrence_node_id_slot ahead of the subtype, from
-- graphitron_occurrence_node_id_slot_step_parameter_rule's query with the select list cut to the
-- slot's columns.
SELECT pr.graph_name,
       sp.argument_coordinate AS coordinate,
       sp.coordinate || ' ' || sp.target_type || ' ' || sp.position || ' ' || sp.parameter_position AS slot,
       'STEP_PARAMETER' AS kind,
       COALESCE(a.list_depth, f.list_depth) AS list_depth,
       rp.binding_type AS erased_class,
       CASE WHEN rp.container = 'ARRAY' THEN rp.element_class END AS element_class,
       CAST(NULL AS VARCHAR) AS delivery,
       rp.container AS container,
       CAST(NULL AS VARCHAR) AS type_source_name,
       CAST(NULL AS VARCHAR) AS declared_type
  FROM graphitron_join_path_step_parameter_pair pr
  JOIN graphitron_join_path_step_parameter_argument sp
    ON sp.graph_name = pr.graph_name AND sp.coordinate = pr.coordinate AND sp.target_type = pr.target_type
   AND sp.position = pr.position AND sp.parameter_position = pr.parameter_position
  JOIN graphitron_join_path_step_routine st
    ON st.graph_name = sp.graph_name AND st.coordinate = sp.coordinate AND st.target_type = sp.target_type
   AND st.position = sp.position
  JOIN sql_routine_parameter rp
    ON rp.source_name = st.routine_source_name AND rp.table_schema = st.table_schema
   AND rp.routine_name = st.routine_name AND rp.position = sp.parameter_position
  JOIN graphitron_occurrence o ON o.graph_name = sp.graph_name AND o.coordinate = sp.argument_coordinate
  LEFT JOIN graphitron_argument a ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
 -- A node id, as the call parameter's rule judges one.
 WHERE pr.graph_name = ?1
   AND (EXISTS (SELECT 1 FROM graphitron_binding_claim cl
                 WHERE cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
                   AND cl.kind = 'NODE_ID')
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k
                    WHERE k.graph_name = o.graph_name AND k.coordinate = o.coordinate))
