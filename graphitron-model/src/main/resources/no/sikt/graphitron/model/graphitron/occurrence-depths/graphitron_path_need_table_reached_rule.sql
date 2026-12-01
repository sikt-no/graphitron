-- The table and node each need of the occurrences at the depth ?3 reaches, once the depth's paths and
-- steps are written and swept: the table its join path reaches, else the table it lands on where no
-- join path meets it; the need's target where that is a node, else the one node over that table,
-- the target deciding where no table is reached.
SELECT pn.graph_name, pn.coordinate, pn.target_type,
       COALESCE(jp.target_source_name, pn.landing_source_name) AS reached_source_name,
       COALESCE(jp.target_schema, pn.landing_schema) AS reached_schema,
       COALESCE(jp.target_table, pn.landing_table) AS reached_table,
       COALESCE(tn.type_name, nt.node_type_name) AS reached_node_type_name
  FROM graphitron_path_need_table pn
  JOIN graphitron_occurrence o ON o.graph_name = pn.graph_name AND o.coordinate = pn.coordinate
  LEFT JOIN graphitron_join_path jp
    ON jp.graph_name = pn.graph_name AND jp.coordinate = pn.coordinate
   AND jp.target_type = pn.target_type
  LEFT JOIN graphitron_node tn
    ON tn.graph_name = pn.graph_name AND tn.type_name = pn.target_type
  LEFT JOIN graphitron_node_table nt
    ON nt.graph_name = pn.graph_name
   AND nt.table_source_name = COALESCE(jp.target_source_name, pn.landing_source_name)
   AND nt.table_schema = COALESCE(jp.target_schema, pn.landing_schema)
   AND nt.table_name = COALESCE(jp.target_table, pn.landing_table)
 WHERE pn.graph_name = ?1 AND pn.touched_at = ?2 AND o.depth = ?3
