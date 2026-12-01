SELECT f.graph_name,
       f.type_name,
       f.field_name,
       COALESCE(ed.item_type_name, f.named_type) AS target_type_name,
       CASE WHEN ed.item_type_name IS NOT NULL THEN f.named_type END AS wrapper_type_name,
       CASE WHEN nt.kind IS NULL THEN CAST(NULL AS BOOLEAN)
            WHEN NOT (f.is_list OR ed.item_type_name IS NOT NULL) OR nt.kind IN ('SCALAR', 'ENUM')
            THEN TRUE ELSE FALSE END AS single_valued, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_field f
  LEFT JOIN graphitron_connection cn
    ON cn.graph_name = f.graph_name AND cn.type_name = f.named_type
  LEFT JOIN graphitron_edge ed
    ON ed.graph_name = cn.graph_name AND ed.type_name = cn.edge_type_name
  LEFT JOIN graphitron_type nt ON nt.graph_name = f.graph_name AND nt.type_name = f.named_type
 WHERE f.graph_name = ?1
