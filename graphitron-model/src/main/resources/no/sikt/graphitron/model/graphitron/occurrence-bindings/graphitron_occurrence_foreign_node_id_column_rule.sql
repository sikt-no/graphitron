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
-- Under a @construct: each key slot's column is the one the pair filling it lands on in the row the
-- construct occurrence is read from, as graphitron_construct_slot pairs them and
-- graphitron_argmapping_landing_column states, on the bound table, which the binding already required
-- every slot to land on.
SELECT DISTINCT o.graph_name,
       o.coordinate,
       lc.table_schema || '.' || lc.table_name,
       cs.position,
       lc.table_source_name,
       lc.table_schema,
       lc.table_name,
       lc.column_name
  FROM graphitron_occurrence o
  JOIN graphitron_occurrence po
    ON po.graph_name = o.graph_name AND po.coordinate = o.parent_coordinate
  JOIN graphitron_construct_slot cs
    ON cs.graph_name = po.graph_name AND cs.coordinate = po.element_coordinate
   AND cs.element_coordinate = o.element_coordinate
  JOIN graphitron_argmapping_landing_column lc
    ON lc.graph_name = cs.graph_name AND lc.coordinate = cs.coordinate
   AND lc.directive_name = cs.directive_name AND lc.ordinal = cs.ordinal AND lc.owner = cs.owner
   AND lc.target_kind = cs.target_kind AND lc.target_name = cs.target_name
   AND lc.call_coordinate = po.coordinate
 WHERE o.graph_name = ?1
   -- the table the occurrence's need lands on
   AND EXISTS (SELECT 1 FROM graphitron_path_need_table n
                WHERE n.graph_name = o.graph_name AND n.coordinate = o.coordinate
                  AND n.landing_source_name = lc.table_source_name AND n.landing_schema = lc.table_schema
                  AND n.landing_table = lc.table_name)
   -- the foreign node id binding this occurrence holds on that table
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_foreign_node_id f
                WHERE f.graph_name = o.graph_name AND f.coordinate = o.coordinate
                  AND f.bound = lc.table_schema || '.' || lc.table_name)
