-- The jOOQ record a node id's parent input object is built into: one row per node id occurrence and
-- record class its parent is built into. For example Query.countFilmRecordDatedDrafts(in.filmId:)
-- lands on the FilmRecord its input object is built into.
-- The subtype's rows, written once their slots are.
SELECT o.graph_name,
       o.coordinate,
       bc.class_name,
       bc.coordinate AS parent_coordinate,
       'RECORD' AS kind,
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
