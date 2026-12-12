-- The key columns of each foreign node id, in the order keyColumns was written: each of the
-- element's slots resolved against the bound table by sql_column_spelling, which the binding already
-- required to answer exactly once for every slot. Each position once, however many needs land on the
-- bound table, since the stage table refuses a duplicate key. Under a @construct each key slot is
-- resolved from the pair its mapping fills it with, the arm below.
SELECT DISTINCT f.graph_name,
       f.coordinate,
       f.bound,
       s.position,
       c.source_name AS table_source_name,
       c.table_schema,
       c.table_name,
       c.column_name
  FROM graphitron_occurrence_foreign_node_id f
  JOIN graphitron_occurrence o
    ON o.graph_name = f.graph_name AND o.coordinate = f.coordinate
  JOIN graphitron_element_slot s
    ON s.graph_name = o.graph_name AND s.coordinate = o.element_coordinate
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
   AND n.landing_schema || '.' || n.landing_table = f.bound
  JOIN sql_column_spelling c
    ON c.source_name = n.landing_source_name AND c.table_schema = n.landing_schema
   AND c.table_name = n.landing_table
   AND c.spelling_upper = UPPER(s.spelling) AND c.reach = 1
 WHERE f.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                     JOIN graphql_directive_application d
                       ON d.graph_name = po.graph_name AND d.coordinate = po.element_coordinate
                      AND d.directive_name = 'construct'
                    WHERE po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate)
UNION ALL
-- Under a @construct: each key slot's column is the one the pair filling it names, a one-name path
-- in the parent's row, as graphitron_construct_slot pairs them, resolved on the bound table, which the
-- binding already required to answer exactly once for every slot.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       n.landing_schema || '.' || n.landing_table,
       cs.position,
       c.source_name,
       c.table_schema,
       c.table_name,
       c.column_name
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence po
    ON po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
  JOIN graphitron_construct_slot cs
    ON cs.graph_name = po.graph_name AND cs.coordinate = po.element_coordinate
   AND cs.element_coordinate = o.element_coordinate
  JOIN graphitron_argmapping_pair p
    ON p.graph_name = cs.graph_name AND p.coordinate = cs.coordinate
   AND p.directive_name = cs.directive_name AND p.ordinal = cs.ordinal AND p.owner = cs.owner
   AND p.target_kind = cs.target_kind AND p.target_name = cs.target_name
  JOIN graphitron_path_need_table n
    ON n.graph_name = o.graph_name AND n.coordinate = o.coordinate
  JOIN sql_column_spelling c
    ON c.source_name = n.landing_source_name AND c.table_schema = n.landing_schema
   AND c.table_name = n.landing_table
   AND c.spelling_upper = UPPER(p.path_head) AND c.reach = 1
 WHERE o.graph_name = ?1 AND p.context = 'ROW' AND p.path_segments = 1
   -- the foreign node id binding this occurrence holds on that table
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_foreign_node_id f
                WHERE f.graph_name = o.graph_name AND f.coordinate = o.coordinate
                  AND f.bound = n.landing_schema || '.' || n.landing_table)
