-- The call parameter a node id lands on: one row per parameter an ARGUMENT fill hands a node id. For
-- example Query.film(id:) lands on the id parameter of FilmLookupService.lookup, and
-- Query.languagesByPrimitive(ref:) on the languageId parameter its pair projects language_id into.
-- The slot each is, written into graphitron_occurrence_node_id_slot ahead of the subtype, from
-- graphitron_occurrence_node_id_slot_parameter_rule's query with the select list cut to the slot's
-- columns, after the routine producer it reads for a routine's parameters. What it gathers its values
-- in is read off the declaration once: an array where the code census captures one, a list or a set by
-- the class it erases to, one value where it takes one, a Map among them; none where it takes many in
-- any other class, a Collection among them.
SELECT cp.graph_name,
       cp.coordinate AS coordinate,
       cp.call_coordinate || ' ' || cp.call || ' ' || cp.position AS slot,
       'PARAMETER' AS kind,
       COALESCE(a.list_depth, f.list_depth) AS list_depth,
       mp.erased_class,
       COALESCE(pa.component_class, mp.element_class) AS element_class,
       mp.delivery,
       CASE WHEN pa.component_class IS NOT NULL THEN 'ARRAY'
            WHEN mp.erased_class = 'java.util.List' THEN 'LIST'
            WHEN mp.erased_class = 'java.util.Set' THEN 'SET'
            WHEN mp.delivery = 'MANY' THEN NULL
            WHEN mp.erased_class IS NOT NULL THEN 'SINGLE' END AS container,
       mp.source_name AS type_source_name,
       mp.parameter_type AS declared_type
  FROM graphitron_occurrence_binding_parameter cp
  JOIN graphitron_occurrence o ON o.graph_name = cp.graph_name AND o.coordinate = cp.coordinate
  JOIN graphitron_occurrence_call_method m
    ON m.graph_name = cp.graph_name AND m.coordinate = cp.call_coordinate AND m.call = cp.call
  JOIN code_method_parameter mp
    ON mp.source_name = m.method_source_name AND mp.class_name = m.method_class_name
   AND mp.method_name = m.method_name AND mp.descriptor = m.method_descriptor
   AND mp.position = cp.position
  -- The array the parameter is declared as, where it is one, and the component it holds.
  LEFT JOIN code_method_parameter_array pa
    ON pa.source_name = mp.source_name AND pa.class_name = mp.class_name AND pa.method_name = mp.method_name
   AND pa.descriptor = mp.descriptor AND pa.position = mp.position
  LEFT JOIN graphitron_argument a ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
 -- A node id: one written with @nodeId, whether or not it binds a node table, or one the
 -- binding infers, an id: ID with neither @nodeId nor @field.
 WHERE cp.graph_name = ?1
   AND (EXISTS (SELECT 1 FROM graphitron_binding_claim cl
                 WHERE cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
                   AND cl.kind = 'NODE_ID')
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k
                    WHERE k.graph_name = o.graph_name AND k.coordinate = o.coordinate))
UNION ALL
-- A root @routine's parameter, a position of the generated method the routine is called through:
-- its class is the binding type the catalog states, one value and never a collection, and it names
-- no declared type the code census decomposes.
SELECT cp.graph_name, cp.coordinate, cp.call_coordinate || ' ' || cp.call || ' ' || cp.position,
       'PARAMETER', COALESCE(a.list_depth, f.list_depth), rp.binding_type, CAST(NULL AS VARCHAR),
       CAST(NULL AS VARCHAR), 'SINGLE', CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR)
  FROM graphitron_occurrence_binding_parameter cp
  JOIN graphitron_occurrence o ON o.graph_name = cp.graph_name AND o.coordinate = cp.coordinate
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = cp.graph_name AND pr.coordinate = cp.call_coordinate
  JOIN sql_routine_parameter rp
    ON rp.source_name = pr.routine_source_name AND rp.table_schema = pr.table_schema
   AND rp.routine_name = pr.routine_name AND rp.position = cp.position
  LEFT JOIN graphitron_argument a ON a.graph_name = o.graph_name AND a.coordinate = o.element_coordinate
  LEFT JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
 -- A node id, as above.
 WHERE cp.graph_name = ?1 AND cp.call_kind = 'ROUTINE'
   AND (EXISTS (SELECT 1 FROM graphitron_binding_claim cl
                 WHERE cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
                   AND cl.kind = 'NODE_ID')
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k
                    WHERE k.graph_name = o.graph_name AND k.coordinate = o.coordinate))
