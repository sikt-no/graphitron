-- The column of a built jOOQ record a key position of a node id lands in: one row per record landing,
-- node table and key position, in the shape graphitron_occurrence_node_id_slot_record_column stores.
-- For example Query.countFilmRecordDatedDrafts(in.filmId:) lands film_id in the FilmRecord its input
-- object is built into, and an actor id inside an input built into a FilmActorRecord lands in
-- film_actor.actor_id, which film_actor_actor_id_fkey carries back from actor.actor_id.
-- Carried back to the record's table: the column the node id's one-step path pairs with the key
-- column, as graphitron_occurrence_node_id_carried states it. A longer path carries nothing.
SELECT sr.graph_name,
       sr.coordinate,
       sr.class_name,
       c.bound,
       c.position AS key_position,
       bc.record_source_name AS column_source_name,
       bc.record_schema AS column_schema,
       bc.record_table AS column_table,
       c.column_name,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_node_id_slot_record sr
  JOIN graphitron_occurrence_built_class bc
    ON bc.graph_name = sr.graph_name AND bc.coordinate = sr.parent_coordinate
   AND bc.class_name = sr.class_name
  JOIN graphitron_occurrence_node_id_carried c
    ON c.graph_name = sr.graph_name AND c.coordinate = sr.coordinate
   AND c.table_source_name = bc.record_source_name AND c.table_schema = bc.record_schema
   AND c.table_name = bc.record_table
 WHERE sr.graph_name = ?1
UNION ALL
-- A record of the node's own table, with no path from it: the key's own columns.
SELECT sr.graph_name, sr.coordinate, sr.class_name, n.bound, n.position,
       bc.record_source_name, bc.record_schema, bc.record_table, n.column_name, CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_node_id_slot_record sr
  JOIN graphitron_occurrence_built_class bc
    ON bc.graph_name = sr.graph_name AND bc.coordinate = sr.parent_coordinate
   AND bc.class_name = sr.class_name
  JOIN graphitron_occurrence_node_id n
    ON n.graph_name = sr.graph_name AND n.coordinate = sr.coordinate
   AND n.table_source_name = bc.record_source_name AND n.table_schema = bc.record_schema
   AND n.table_name = bc.record_table
 WHERE sr.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step st
                    WHERE st.graph_name = sr.graph_name AND st.coordinate = sr.coordinate
                      AND st.position = 0 AND st.from_source_name = bc.record_source_name
                      AND st.from_schema = bc.record_schema AND st.from_table = bc.record_table)
