SELECT k.graph_name,
       k.element_coordinate,
       k.target_type,
       k.constraint_source_name,
       k.constraint_schema,
       k.constraint_table,
       k.constraint_name,
       f.parent_column, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_field_first_key k
  JOIN graphitron_tenant_fan_out_key f
    ON f.graph_name = k.graph_name AND f.constraint_source_name = k.constraint_source_name
   AND f.constraint_schema = k.constraint_schema AND f.constraint_table = k.constraint_table
   AND f.constraint_name = k.constraint_name AND f.parent_on_key_table = k.fk_on_from
 WHERE k.graph_name = ?1
