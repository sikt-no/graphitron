-- The jOOQ record a node id's parent input object is built into: one row per node id occurrence and
-- record class its parent is built into. For example Query.countFilmRecordDatedDrafts(in.filmId:)
-- lands on the FilmRecord its input object is built into.
-- The slot each is, written into graphitron_occurrence_node_id_slot ahead of the subtype, from
-- graphitron_occurrence_node_id_slot_record_rule's query with the select list cut to the slot's
-- columns: the record class is the slot and its erased class.
SELECT o.graph_name,
       o.coordinate,
       bc.class_name AS slot,
       'RECORD' AS kind,
       f.list_depth,
       bc.class_name AS erased_class,
       CAST(NULL AS VARCHAR) AS element_class,
       CAST(NULL AS VARCHAR) AS delivery,
       bc.class_source_ref AS type_source_name,
       bc.class_name_ref AS declared_type,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence o
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_occurrence_built_class bc
    ON bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate AND bc.record_table IS NOT NULL
 -- A node id: one written with @nodeId, whether or not it binds a node table, or one the
 -- binding infers, an id: ID with neither @nodeId nor @field.
 WHERE o.graph_name = ?1
   AND (EXISTS (SELECT 1 FROM graphitron_binding_claim cl
                 WHERE cl.graph_name = o.graph_name AND cl.coordinate = o.element_coordinate
                   AND cl.kind = 'NODE_ID')
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k
                    WHERE k.graph_name = o.graph_name AND k.coordinate = o.coordinate))
